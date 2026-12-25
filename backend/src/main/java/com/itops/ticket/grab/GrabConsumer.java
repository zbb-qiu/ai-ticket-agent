package com.itops.ticket.grab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.cache.TicketCache;
import com.itops.ticket.dto.GrabResultVO;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.grab.GrabPersistService.PersistResult;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.service.NotificationService;
import com.itops.ticket.service.StatsService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 抢单异步落库消费者：
 * - 消费异常抛回 RECONSUME_LATER 由 RocketMQ 自动重试（并发消费默认最多 16 次），超过后进入 %DLQ%{consumer-group}
 * - 落库成功后：移除 grab:pending、删除详情缓存、通知报单人、通过 SSE 推送最终结果
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class GrabConsumer {

    private final DefaultMQPushConsumer consumer;

    public GrabConsumer(@Value("${app.rocketmq.namesrv}") String namesrv,
                        @Value("${app.rocketmq.consumer-group}") String consumerGroup,
                        ObjectMapper objectMapper,
                        GrabPersistService persistService,
                        GrabStore grabStore,
                        TicketCache ticketCache,
                        GrabSseService sseService,
                        TicketMapper ticketMapper,
                        NotificationService notificationService,
                        StatsService statsService) throws Exception {
        this.consumer = new DefaultMQPushConsumer(consumerGroup);
        this.consumer.setNamesrvAddr(namesrv);
        this.consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_LAST_OFFSET);
        this.consumer.subscribe(GrabProducer.TOPIC, "*");
        this.consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                try {
                    handle(message, objectMapper, persistService, grabStore, ticketCache, sseService,
                            ticketMapper, notificationService, statsService);
                } catch (Exception e) {
                    log.error("抢单消息消费异常，稍后重试: msgId={}", message.getMsgId(), e);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        this.consumer.start();
        log.info("RocketMQ 抢单消费者已启动: group={}, topic={}", consumerGroup, GrabProducer.TOPIC);
    }

    private void handle(MessageExt message, ObjectMapper objectMapper, GrabPersistService persistService,
                        GrabStore grabStore, TicketCache ticketCache, GrabSseService sseService,
                        TicketMapper ticketMapper, NotificationService notificationService, StatsService statsService)
            throws Exception {
        GrabMessage payload = objectMapper.readValue(message.getBody(), GrabMessage.class);
        String traceId = payload.getTraceId() != null ? payload.getTraceId() : message.getUserProperty("traceId");
        Long ticketId = payload.getTicketId();
        Long userId = payload.getUserId();

        PersistResult result = persistService.persist(ticketId, userId);
        switch (result) {
            case APPLIED -> {
                grabStore.removePending(ticketId, userId);
                // DB 已落库：删详情缓存，前端随后查详情能看到「处理中 + 处理人」
                ticketCache.evict(ticketId);
                statsService.evict();
                sseService.sendResult(userId, new GrabResultVO(ticketId, true, "抢单成功", traceId));
                // 通知报单人：工单已被受理
                Ticket ticket = ticketMapper.selectById(ticketId);
                if (ticket != null) {
                    notificationService.notify(ticket.getCreatorId(), "GRAB", "工单已被受理",
                            "工单 #" + ticketId + "「" + ticket.getTitle() + "」已被工程师受理，处理中", "TICKET", ticketId);
                }
                log.info("[traceId={}] 抢单落库成功: ticketId={}, userId={}, msgId={}", traceId, ticketId, userId, message.getMsgId());
            }
            case ALREADY_APPLIED -> {
                // 重复消息：清理待落库记录即可，不重复推送 SSE
                grabStore.removePending(ticketId, userId);
                log.info("[traceId={}] 重复消息幂等跳过: ticketId={}, userId={}", traceId, ticketId, userId);
            }
            case CONFLICT -> {
                grabStore.removePending(ticketId, userId);
                // 状态缓存回源 DB，清掉过期的预占信息
                grabStore.evictStatus(ticketId);
                // 预占成功但落库冲突（工单已被他人处理/状态变更）：必须推送失败结果，否则前端一直等不到结论
                sseService.sendResult(userId, new GrabResultVO(ticketId, false, "工单已被他人处理，请刷新列表", traceId));
                log.warn("[traceId={}] 抢单落库冲突（工单已被他人处理或状态已变更）: ticketId={}, userId={}", traceId, ticketId, userId);
            }
            case TICKET_NOT_FOUND -> {
                grabStore.removePending(ticketId, userId);
                sseService.sendResult(userId, new GrabResultVO(ticketId, false, "工单不存在或已被删除", traceId));
                log.warn("[traceId={}] 工单不存在，丢弃消息: ticketId={}", traceId, ticketId);
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        consumer.shutdown();
    }
}
