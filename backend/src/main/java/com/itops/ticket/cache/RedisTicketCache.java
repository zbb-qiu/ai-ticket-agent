package com.itops.ticket.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.TicketDetailVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RBucket;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 基于 Redis + Redisson 的工单详情缓存实现：
 * - 穿透：布隆过滤器（ticket:bloom）+ 空值缓存（短 TTL 2 分钟）
 * - 击穿：互斥锁重建（lock:ticket:rebuild:{id}）+ 锁内二次检查缓存 + 启动预热热点工单
 * - 雪崩：过期时间随机 30±5 分钟
 * - 一致性：Cache Aside，DB 更新成功后删缓存
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
public class RedisTicketCache implements TicketCache {

    /** v2 结构变更（新增 SLA/处理组/满意度等字段）升级 key 前缀，旧缓存自然过期，避免反序列化缺字段 */
    public static final String DETAIL_KEY_PREFIX = "ticket:detail:v2:";
    public static final String BLOOM_KEY = "ticket:bloom";
    public static final String REBUILD_LOCK_PREFIX = "lock:ticket:rebuild:";
    public static final String NULL_MARKER = "__NULL__";

    private static final long NULL_TTL_MINUTES = 2;
    private static final long BLOOM_EXPECTED_INSERTIONS = 100_000L;
    private static final double BLOOM_FALSE_PROBABILITY = 0.01;
    private static final int TTL_MIN_SECONDS = 25 * 60;
    private static final int TTL_MAX_SECONDS = 35 * 60;
    private static final int MAX_EVICT_RETRIES = 3;

    private final RedissonClient redisson;
    private final ObjectMapper objectMapper;
    /** 删除失败的 ticketId 重试队列（内存队列，进程重启丢失后由 TTL 自然过期兜底） */
    private final Queue<EvictTask> evictRetryQueue = new ConcurrentLinkedQueue<>();

    @Override
    public boolean mightExist(Long ticketId) {
        RBloomFilter<Long> bloom = redisson.getBloomFilter(BLOOM_KEY);
        // 布隆过滤器丢失（Redis 重启/尚未初始化）时放行给缓存和 DB 兜底，避免把全部工单误判为不存在
        if (!bloom.isExists()) {
            return true;
        }
        return bloom.contains(ticketId);
    }

    @Override
    public String getRaw(Long ticketId) {
        return bucket(ticketId).get();
    }

    @Override
    public TicketDetailVO decode(String raw) {
        if (NULL_MARKER.equals(raw)) {
            throw new BusinessException(ResultCode.TICKET_NOT_FOUND);
        }
        try {
            return objectMapper.readValue(raw, TicketDetailVO.class);
        } catch (JsonProcessingException e) {
            // 缓存内容损坏或结构变更：按未命中处理，回源 DB 后覆盖
            log.warn("工单详情缓存反序列化失败，按未命中处理: {}", e.getMessage());
            return null;
        }
    }

    @Override
    public void put(Long ticketId, TicketDetailVO detail) {
        // 随机 TTL 打散过期时间，防止大量 key 同时失效造成缓存雪崩
        int ttlSeconds = ThreadLocalRandom.current().nextInt(TTL_MIN_SECONDS, TTL_MAX_SECONDS + 1);
        try {
            bucket(ticketId).set(objectMapper.writeValueAsString(detail), ttlSeconds, TimeUnit.SECONDS);
        } catch (JsonProcessingException e) {
            log.warn("工单详情序列化失败，跳过写缓存: ticketId={}", ticketId, e);
        }
    }

    @Override
    public void putNull(Long ticketId) {
        bucket(ticketId).set(NULL_MARKER, NULL_TTL_MINUTES, TimeUnit.MINUTES);
    }

    @Override
    public void evict(Long ticketId) {
        try {
            bucket(ticketId).delete();
        } catch (Exception e) {
            // 删缓存失败不能影响主流程（此时 DB 已提交）：记录日志并放入重试队列，由定时任务补偿删除
            log.error("删除工单详情缓存失败，加入补偿重试队列: ticketId={}", ticketId, e);
            evictRetryQueue.offer(new EvictTask(ticketId, 0));
        }
    }

    /** 补偿重试：每 30s 处理一次删除失败的 key，超过最大次数后放弃（由 TTL 自然过期兜底） */
    @Scheduled(fixedDelay = 30_000L)
    public void retryFailedEvicts() {
        int size = evictRetryQueue.size();
        for (int i = 0; i < size; i++) {
            EvictTask task = evictRetryQueue.poll();
            if (task == null) {
                break;
            }
            try {
                bucket(task.ticketId()).delete();
                log.info("补偿删除工单详情缓存成功: ticketId={}, attempts={}", task.ticketId(), task.attempts() + 1);
            } catch (Exception e) {
                int attempts = task.attempts() + 1;
                if (attempts >= MAX_EVICT_RETRIES) {
                    log.error("补偿删除工单详情缓存已达上限({}次)，等待 TTL 自然过期: ticketId={}", MAX_EVICT_RETRIES, task.ticketId());
                } else {
                    evictRetryQueue.offer(new EvictTask(task.ticketId(), attempts));
                }
            }
        }
    }

    private record EvictTask(Long ticketId, int attempts) {
    }

    @Override
    public void addToBloom(Long ticketId) {
        RBloomFilter<Long> bloom = redisson.getBloomFilter(BLOOM_KEY);
        if (!bloom.isExists()) {
            // 布隆过滤器丢失（Redis 重启/清空）时不能只把新工单加进去：残缺的过滤器会把老工单误判为「一定不存在」。
            // 此时 mightExist 放行给 DB 兜底，等应用重启由 TicketCacheInitializer 按 DB 全量重建
            log.warn("布隆过滤器不存在，跳过新增: ticketId={}（等待应用重启全量重建）", ticketId);
            return;
        }
        bloom.add(ticketId);
    }

    @Override
    public void initBloom(Collection<Long> existingIds) {
        RBloomFilter<Long> bloom = redisson.getBloomFilter(BLOOM_KEY);
        // tryInit 幂等：已初始化时不会清空原有数据
        bloom.tryInit(BLOOM_EXPECTED_INSERTIONS, BLOOM_FALSE_PROBABILITY);
        for (Long id : existingIds) {
            bloom.add(id);
        }
    }

    @Override
    public <T> T rebuildWithLock(Long ticketId, Supplier<T> loader) {
        RLock lock = redisson.getLock(REBUILD_LOCK_PREFIX + ticketId);
        // 同一时刻只允许一个线程回源 DB 重建缓存，其余线程阻塞等待后直接命中新缓存
        lock.lock();
        try {
            return loader.get();
        } finally {
            lock.unlock();
        }
    }

    private RBucket<String> bucket(Long ticketId) {
        // 显式使用 StringCodec，缓存值在 redis-cli 中可读，便于排查
        return redisson.getBucket(DETAIL_KEY_PREFIX + ticketId, StringCodec.INSTANCE);
    }
}
