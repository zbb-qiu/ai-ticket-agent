package com.itops.ticket.grab;

import com.itops.ticket.cache.TicketCache;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.mapper.TicketMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * 补偿任务：每 30s 扫描 grab:pending 中「预占超过 10s 仍未落库」的记录并重投 MQ，
 * 覆盖 MQ 消息丢失、消费者长时间不可用等场景（正常消费成功后记录会被移除）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class GrabCompensator {

    /** 超过该时长仍未落库视为异常（正常消费在毫秒级完成） */
    private static final long STALE_MILLIS = 10_000L;
    private static final int BATCH_SIZE = 100;

    private final GrabStore grabStore;
    private final GrabProducer grabProducer;
    private final TicketMapper ticketMapper;
    private final TicketCache ticketCache;

    @Scheduled(fixedDelay = 30_000L, initialDelay = 30_000L)
    public void compensate() {
        long before = System.currentTimeMillis() - STALE_MILLIS;
        List<String> staleMembers = grabStore.findStalePending(before, BATCH_SIZE);
        if (staleMembers.isEmpty()) {
            return;
        }
        for (String member : staleMembers) {
            try {
                handleStale(member);
            } catch (Exception e) {
                log.error("补偿任务处理失败: member={}", member, e);
            }
        }
    }

    private void handleStale(String member) throws Exception {
        String[] parts = member.split(":");
        if (parts.length != 2) {
            log.warn("非法的 grab:pending 记录，忽略: {}", member);
            return;
        }
        Long ticketId = Long.valueOf(parts[0]);
        Long userId = Long.valueOf(parts[1]);

        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            grabStore.removePending(ticketId, userId);
            return;
        }
        boolean persisted = Integer.valueOf(TicketStatus.PROCESSING.getCode()).equals(ticket.getStatus())
                && userId.equals(ticket.getHandlerId());
        if (persisted) {
            // DB 已落库但 pending 未清理（如消费成功后应用崩溃）：补清理
            grabStore.removePending(ticketId, userId);
            ticketCache.evict(ticketId);
            log.info("补偿任务清理已落库的待落库记录: ticketId={}, userId={}", ticketId, userId);
            return;
        }
        if (Integer.valueOf(TicketStatus.PENDING.getCode()).equals(ticket.getStatus())) {
            // 仍是待处理：说明 MQ 消息丢失或尚未落库，刷新时间戳后重投（消费端幂等，重复投递安全）
            grabStore.touchPending(ticketId, userId);
            String traceId = "comp-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            grabProducer.sendGrabMessage(new GrabMessage(ticketId, userId, traceId));
            log.warn("[traceId={}] 补偿任务重投抢单消息: ticketId={}, userId={}", traceId, ticketId, userId);
            return;
        }
        // 工单已被其他流程处理（如管理员指派/关闭）：清理预占，状态缓存回源 DB
        grabStore.removePending(ticketId, userId);
        grabStore.evictStatus(ticketId);
        log.warn("补偿任务清理冲突预占: ticketId={}, userId={}, dbStatus={}", ticketId, userId, ticket.getStatus());
    }
}
