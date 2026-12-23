package com.itops.ticket.sla;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.service.SlaService;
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
 * SLA 延时消息消费者：到期前预警 / 到期超时升级。
 * 幂等由 ticketMapper.advanceSlaStatus 的条件更新（sla_status < target）保证，重复消息不会重复通知。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class SlaDelayConsumer {

    private final DefaultMQPushConsumer consumer;

    public SlaDelayConsumer(@Value("${app.rocketmq.namesrv}") String namesrv,
                            ObjectMapper objectMapper,
                            SlaService slaService) throws Exception {
        this.consumer = new DefaultMQPushConsumer("sla-consumer-group");
        this.consumer.setNamesrvAddr(namesrv);
        this.consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_LAST_OFFSET);
        this.consumer.subscribe(SlaDelayProducer.TOPIC, "*");
        this.consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                try {
                    SlaMessage payload = objectMapper.readValue(message.getBody(), SlaMessage.class);
                    slaService.handleDelayEvent(payload.ticketId(), payload.level());
                } catch (Exception e) {
                    log.error("SLA 延时消息处理失败，稍后重试: msgId={}", message.getMsgId(), e);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        this.consumer.start();
        log.info("RocketMQ SLA 延时消息消费者已启动: group=sla-consumer-group, topic={}", SlaDelayProducer.TOPIC);
    }

    @PreDestroy
    public void shutdown() {
        consumer.shutdown();
    }
}
