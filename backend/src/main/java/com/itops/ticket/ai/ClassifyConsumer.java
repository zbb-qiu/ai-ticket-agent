package com.itops.ticket.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.service.TicketService;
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
 * 工单分类消费者：调 Python Agent /classify 拿分类标签、置信度、摘要，回写工单并删详情缓存。
 * Agent 不可用时抛回 RECONSUME_LATER 由 RocketMQ 重试（分类失败不影响工单主流程）。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class ClassifyConsumer {

    private final DefaultMQPushConsumer consumer;

    public ClassifyConsumer(@Value("${app.rocketmq.namesrv}") String namesrv,
                            ObjectMapper objectMapper,
                            TicketMapper ticketMapper,
                            AgentClient agentClient,
                            TicketService ticketService) throws Exception {
        this.consumer = new DefaultMQPushConsumer("classify-consumer-group");
        this.consumer.setNamesrvAddr(namesrv);
        this.consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_LAST_OFFSET);
        this.consumer.subscribe(ClassifyProducer.TOPIC, "*");
        this.consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                try {
                    ClassifyMessage payload = objectMapper.readValue(message.getBody(), ClassifyMessage.class);
                    handle(payload.ticketId(), ticketMapper, agentClient, ticketService);
                } catch (Exception e) {
                    log.error("工单分类消费异常，稍后重试: msgId={}", message.getMsgId(), e);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        this.consumer.start();
        log.info("RocketMQ 工单分类消费者已启动: group=classify-consumer-group, topic={}", ClassifyProducer.TOPIC);
    }

    private void handle(Long ticketId, TicketMapper ticketMapper, AgentClient agentClient, TicketService ticketService) {
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            log.warn("工单不存在，丢弃分类消息: ticketId={}", ticketId);
            return;
        }
        ClassifyResult result = agentClient.classify(ticket.getTitle(), ticket.getDescription());
        ticketService.applyClassifyResult(ticketId, result);
        log.info("工单分类完成: ticketId={}, category={}, confidence={}, mock={}",
                ticketId, result.category(), result.confidence(), result.mock());
    }

    @PreDestroy
    public void shutdown() {
        consumer.shutdown();
    }
}
