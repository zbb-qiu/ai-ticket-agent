package com.itops.ticket.grab;

import java.util.List;

/**
 * 抢单相关的 Redis 操作抽象：
 * - 幂等键 ticket:idem:{userId}:{ticketId}（SET NX EX 600）
 * - 工单状态缓存 ticket:status:{id}（Hash：status / handlerId）
 * - 待落库集合 grab:pending（ZSet，member=ticketId:userId，score=预占时间戳）
 * - 分布式锁 lock:ticket:{id}（Redisson RLock，看门狗续期）
 * 实现：RedisGrabStore（生产/联调）、NoOpGrabStore（测试环境）。
 */
public interface GrabStore {

    /** SET NX EX：返回 true 表示抢到幂等键，false 表示重复提交 */
    boolean tryAcquireIdem(Long userId, Long ticketId);

    void releaseIdem(Long userId, Long ticketId);

    /** 读取状态缓存，null 表示缓存缺失（调用方需回源 DB 并回填） */
    GrabStatus getStatus(Long ticketId);

    void initStatus(Long ticketId, int status, Long handlerId);

    /** 状态变更（指派/解决/关闭）后删除状态缓存，下次抢单时回源 DB */
    void evictStatus(Long ticketId);

    /** 预占：状态改为处理中 + 记录处理人 + 写入 grab:pending */
    void preempt(Long ticketId, Long userId);

    /** 回滚预占：恢复待处理、移除待落库记录、释放幂等键 */
    void rollbackPreempt(Long ticketId, Long userId);

    void removePending(Long ticketId, Long userId);

    /** 重投前刷新时间戳，避免下一轮补偿立刻重复扫描 */
    void touchPending(Long ticketId, Long userId);

    /** 查询 score 早于 beforeTimestamp 的待落库记录（member 格式 ticketId:userId） */
    List<String> findStalePending(long beforeTimestamp, int limit);

    /** 尝试获取工单级分布式锁（tryLock 短等待），返回是否拿到 */
    boolean tryLock(Long ticketId, long waitMillis) throws InterruptedException;

    void unlock(Long ticketId);
}
