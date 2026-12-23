package com.itops.ticket.grab;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 空实现：仅测试环境（app.cache.enabled=false）使用，避免冒烟测试依赖 Redis。
 */
@Component
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "false")
public class NoOpGrabStore implements GrabStore {

    @Override
    public boolean tryAcquireIdem(Long userId, Long ticketId) {
        return true;
    }

    @Override
    public void releaseIdem(Long userId, Long ticketId) {
    }

    @Override
    public GrabStatus getStatus(Long ticketId) {
        return null;
    }

    @Override
    public void initStatus(Long ticketId, int status, Long handlerId) {
    }

    @Override
    public void evictStatus(Long ticketId) {
    }

    @Override
    public void preempt(Long ticketId, Long userId) {
    }

    @Override
    public void rollbackPreempt(Long ticketId, Long userId) {
    }

    @Override
    public void removePending(Long ticketId, Long userId) {
    }

    @Override
    public void touchPending(Long ticketId, Long userId) {
    }

    @Override
    public List<String> findStalePending(long beforeTimestamp, int limit) {
        return List.of();
    }

    @Override
    public boolean tryLock(Long ticketId, long waitMillis) {
        return true;
    }

    @Override
    public void unlock(Long ticketId) {
    }
}
