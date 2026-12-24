package com.itops.ticket.ratelimit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 限流执行器：
 * 1) 生产（app.cache.enabled=true）：Redis ZSET 滑动窗口 + Lua 脚本原子执行，key = rl:{业务}:{主体}；
 * 2) 降级（Redis 异常或缓存关闭，如单元测试）：本地固定窗口（ConcurrentHashMap + synchronized），保证核心接口仍受保护。
 * 滑动窗口相比固定窗口不会在窗口切换瞬间出现 2 倍流量尖刺。
 * RedissonClient 仅在 app.cache.enabled=true 时创建，因此用 ObjectProvider 延迟获取。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateLimitService {

    private static final String LUA_SLIDING_WINDOW = """
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            redis.call('ZREMRANGEBYSCORE', key, 0, now - window)
            local count = redis.call('ZCARD', key)
            if count >= limit then
              return 0
            end
            redis.call('ZADD', key, now, ARGV[4])
            redis.call('PEXPIRE', key, window)
            return 1
            """;

    private final ObjectProvider<RedissonClient> redissonProvider;

    @Value("${app.cache.enabled:true}")
    private boolean redisEnabled;

    private final ConcurrentHashMap<String, LocalWindow> localWindows = new ConcurrentHashMap<>();

    public boolean tryAcquire(String key, int limit, int windowSeconds) {
        if (limit <= 0 || windowSeconds <= 0) {
            return true;
        }
        if (redisEnabled) {
            RedissonClient redisson = redissonProvider.getIfAvailable();
            if (redisson != null) {
                try {
                    List<Object> keys = Collections.singletonList("rl:" + key);
                    Long result = redisson.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE,
                            LUA_SLIDING_WINDOW, RScript.ReturnType.INTEGER, keys,
                            String.valueOf(System.currentTimeMillis()),
                            String.valueOf(windowSeconds * 1000L),
                            String.valueOf(limit),
                            UUID.randomUUID().toString());
                    return result != null && result == 1L;
                } catch (Exception e) {
                    // Redis 故障不能阻断业务，降级到单机限流
                    log.warn("Redis 限流执行失败，降级本地限流: key={}, err={}", key, e.getMessage());
                }
            }
        }
        return localTryAcquire(key, limit, windowSeconds);
    }

    private boolean localTryAcquire(String key, int limit, int windowSeconds) {
        long now = System.currentTimeMillis();
        if (localWindows.size() > 10000) {
            localWindows.entrySet().removeIf(e -> now - e.getValue().windowStart > 600_000L);
        }
        LocalWindow window = localWindows.computeIfAbsent(key, k -> new LocalWindow(now, 0));
        synchronized (window) {
            if (now - window.windowStart >= windowSeconds * 1000L) {
                window.windowStart = now;
                window.count = 0;
            }
            if (window.count >= limit) {
                return false;
            }
            window.count++;
            return true;
        }
    }

    private static final class LocalWindow {
        private long windowStart;
        private int count;

        private LocalWindow(long windowStart, int count) {
            this.windowStart = windowStart;
            this.count = count;
        }
    }
}
