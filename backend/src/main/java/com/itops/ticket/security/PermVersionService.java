package com.itops.ticket.security;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 权限版本号：角色权限点变更或用户角色/停用变更时递增，JWT 中携带签发时的版本号（pv）。
 * 请求进入过滤器时比对版本：不一致则回源 DB 重新加载用户最新角色/部门/权限点，
 * 从而在不强制重新登录的前提下让权限变更实时生效（同时解决旧 token 权限回收滞后问题）。
 * 生产存 Redis（多实例共享），缓存关闭/Redis 异常时降级进程内版本号（单机测试可用）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PermVersionService {

    private static final String VERSION_KEY = "perm:version";

    private final ObjectProvider<RedissonClient> redissonProvider;

    @Value("${app.cache.enabled:true}")
    private boolean redisEnabled;

    private final AtomicLong localVersion = new AtomicLong(0);

    public long currentVersion() {
        RedissonClient redisson = redisEnabled ? redissonProvider.getIfAvailable() : null;
        if (redisson != null) {
            try {
                RAtomicLong counter = redisson.getAtomicLong(VERSION_KEY);
                return counter.get();
            } catch (Exception e) {
                log.warn("读取 Redis 权限版本失败，降级本地版本号: {}", e.getMessage());
            }
        }
        return localVersion.get();
    }

    public long bumpVersion() {
        RedissonClient redisson = redisEnabled ? redissonProvider.getIfAvailable() : null;
        if (redisson != null) {
            try {
                RAtomicLong counter = redisson.getAtomicLong(VERSION_KEY);
                return counter.incrementAndGet();
            } catch (Exception e) {
                log.warn("递增 Redis 权限版本失败，降级本地版本号: {}", e.getMessage());
            }
        }
        return localVersion.incrementAndGet();
    }
}
