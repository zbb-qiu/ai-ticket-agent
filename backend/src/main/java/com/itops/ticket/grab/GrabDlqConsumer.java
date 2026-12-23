package com.itops.ticket.grab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.dto.GrabResultVO;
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
 * 死信消费者：订阅 %DLQ%{consumer-group}，消息重试耗尽后在此记录告警，
 * 回滚 Redis 预占让工单恢复可抢，并通过 SSE 通知用户失败。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class GrabDlqConsumer {

    private DefaultMQPushConsumer dlqConsumer;

    public GrabDlqConsumer(@Value("${app.rocketmq.namesrv}") String namesrv,
                           @Value("${app.rocketmq.consumer-group}") String consumerGroup,
                           ObjectMapper objectMapper,
                           GrabStore grabStore,
                           GrabSseService sseService) {
        String dlqTopic = "%DLQ%" + consumerGroup;
        try {
            DefaultMQPushConsumer consumer = new DefaultMQPushConsumer(consumerGroup + "-dlq");
            consumer.setNamesrvAddr(namesrv);
            // 死信可能早已堆积，从第一条开始消费
            consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
            consumer.subscribe(dlqTopic, "*");
            consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
                for (MessageExt message : messages) {
                    try {
                        GrabMessage payload = objectMapper.readValue(message.getBody(), GrabMessage.class);
                        String traceId = payload.getTraceId();
                        log.error("[DLQ][traceId={}] 抢单消息重试耗尽进入死信: ticketId={}, userId={}, msgId={}, reconsumeTimes={}",
                                traceId, payload.getTicketId(), payload.getUserId(), message.getMsgId(), message.getReconsumeTimes());
                        // 回滚预占：工单恢复「待处理」，用户可重新抢
                        grabStore.rollbackPreempt(payload.getTicketId(), payload.getUserId());
                        sseService.sendResult(payload.getUserId(),
                                new GrabResultVO(payload.getTicketId(), false, "抢单落库失败，请重试", traceId));
                    } catch (Exception e) {
                        // 死信本身解析/处理失败：记录后确认，避免死信无限重试
                        log.error("处理死信消息失败: msgId={}", message.getMsgId(), e);
                    }
                }
                return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
            });
            consumer.start();
            this.dlqConsumer = consumer;
            log.info("RocketMQ 抢单死信消费者已启动: topic={}", dlqTopic);
        } catch (Exception e) {
            // 死信 Topic 在第一次有消息进入死信前可能不存在，启动失败不影响主流程
            log.warn("死信消费者启动失败（不影响主流程）: topic={}, reason={}", dlqTopic, e.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        if (dlqConsumer != null) {
            dlqConsumer.shutdown();
        }
    }
}
