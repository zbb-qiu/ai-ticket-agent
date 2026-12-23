package com.itops.ticket.grab;

import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RMap;
import org.redisson.api.RScoredSortedSet;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 基于 Redis + Redisson 的抢单存储实现。key 命名与 03 技术方案 3.2 保持一致。
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
public class RedisGrabStore implements GrabStore {

    public static final String STATUS_KEY_PREFIX = "ticket:status:";
    public static final String IDEM_KEY_PREFIX = "ticket:idem:";
    public static final String PENDING_KEY = "grab:pending";
    public static final String LOCK_KEY_PREFIX = "lock:ticket:";

    private static final long IDEM_TTL_MINUTES = 10;
    private static final String FIELD_STATUS = "status";
    private static final String FIELD_HANDLER = "handlerId";

    private final RedissonClient redisson;

    @Override
    public boolean tryAcquireIdem(Long userId, Long ticketId) {
        // SET key 1 NX EX 600：SETNX + 过期时间原子执行
        return idemBucket(userId, ticketId).trySet("1", IDEM_TTL_MINUTES, TimeUnit.MINUTES);
    }

    @Override
    public void releaseIdem(Long userId, Long ticketId) {
        idemBucket(userId, ticketId).delete();
    }

    @Override
    public GrabStatus getStatus(Long ticketId) {
        Map<String, String> map = statusMap(ticketId).readAllMap();
        String status = map.get(FIELD_STATUS);
        if (!StringUtils.hasText(status)) {
            return null;
        }
        String handler = map.get(FIELD_HANDLER);
        return new GrabStatus(Integer.parseInt(status), StringUtils.hasText(handler) ? Long.valueOf(handler) : null);
    }

    @Override
    public void initStatus(Long ticketId, int status, Long handlerId) {
        RMap<String, String> map = statusMap(ticketId);
        map.put(FIELD_STATUS, String.valueOf(status));
        if (handlerId == null) {
            map.remove(FIELD_HANDLER);
        } else {
            map.put(FIELD_HANDLER, String.valueOf(handlerId));
        }
    }

    @Override
    public void evictStatus(Long ticketId) {
        statusMap(ticketId).delete();
    }

    @Override
    public void preempt(Long ticketId, Long userId) {
        RMap<String, String> map = statusMap(ticketId);
        map.put(FIELD_STATUS, "1");
        map.put(FIELD_HANDLER, String.valueOf(userId));
        pendingSet().add(System.currentTimeMillis(), pendingMember(ticketId, userId));
    }

    @Override
    public void rollbackPreempt(Long ticketId, Long userId) {
        RMap<String, String> map = statusMap(ticketId);
        map.put(FIELD_STATUS, "0");
        map.remove(FIELD_HANDLER);
        pendingSet().remove(pendingMember(ticketId, userId));
        releaseIdem(userId, ticketId);
    }

    @Override
    public void removePending(Long ticketId, Long userId) {
        pendingSet().remove(pendingMember(ticketId, userId));
    }

    @Override
    public void touchPending(Long ticketId, Long userId) {
        pendingSet().add(System.currentTimeMillis(), pendingMember(ticketId, userId));
    }

    @Override
    public List<String> findStalePending(long beforeTimestamp, int limit) {
        // score 取预占时间戳（毫秒），按分数区间取出超时未落库的记录
        Collection<String> members = pendingSet().valueRange(0, true, beforeTimestamp, true);
        if (members == null || members.isEmpty()) {
            return List.of();
        }
        return new ArrayList<>(members).subList(0, Math.min(limit, members.size()));
    }

    @Override
    public boolean tryLock(Long ticketId, long waitMillis) throws InterruptedException {
        // 只传等待时间不传 leaseTime：启用 Redisson 看门狗自动续期，避免业务没执行完锁先过期
        return lock(ticketId).tryLock(waitMillis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void unlock(Long ticketId) {
        RLock lock = lock(ticketId);
        // 只释放当前线程持有的锁；若因等待超时未持有，unlock 会抛 IllegalMonitorStateException，这里忽略
        if (lock.isHeldByCurrentThread()) {
            lock.unlock();
        }
    }

    public static String pendingMember(Long ticketId, Long userId) {
        return ticketId + ":" + userId;
    }

    private RLock lock(Long ticketId) {
        return redisson.getLock(LOCK_KEY_PREFIX + ticketId);
    }

    private RMap<String, String> statusMap(Long ticketId) {
        return redisson.getMap(STATUS_KEY_PREFIX + ticketId, StringCodec.INSTANCE);
    }

    private org.redisson.api.RBucket<String> idemBucket(Long userId, Long ticketId) {
        return redisson.getBucket(IDEM_KEY_PREFIX + userId + ":" + ticketId, StringCodec.INSTANCE);
    }

    private RScoredSortedSet<String> pendingSet() {
        return redisson.getScoredSortedSet(PENDING_KEY, StringCodec.INSTANCE);
    }
}
