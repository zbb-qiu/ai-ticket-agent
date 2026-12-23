package com.itops.ticket.cache;

import com.itops.ticket.dto.TicketDetailVO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.function.Supplier;

/**
 * 空缓存实现：测试环境（app.cache.enabled=false）使用，所有操作直接穿透到 DB。
 */
@Component
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "false")
public class NoOpTicketCache implements TicketCache {

    @Override
    public boolean mightExist(Long ticketId) {
        return true;
    }

    @Override
    public String getRaw(Long ticketId) {
        return null;
    }

    @Override
    public TicketDetailVO decode(String raw) {
        return null;
    }

    @Override
    public void put(Long ticketId, TicketDetailVO detail) {
    }

    @Override
    public void putNull(Long ticketId) {
    }

    @Override
    public void evict(Long ticketId) {
    }

    @Override
    public void addToBloom(Long ticketId) {
    }

    @Override
    public void initBloom(Collection<Long> existingIds) {
    }

    @Override
    public <T> T rebuildWithLock(Long ticketId, Supplier<T> loader) {
        return loader.get();
    }
}
