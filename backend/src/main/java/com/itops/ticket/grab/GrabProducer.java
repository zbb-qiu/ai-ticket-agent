package com.itops.ticket.grab;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.common.message.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 抢单消息生产者：同步发送并等待 Broker 确认，调用方根据 SendResult 决定是否回滚预占。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class GrabProducer {

    public static final String TOPIC = "ticket-grab-topic";

    private final DefaultMQProducer producer;
    private final ObjectMapper objectMapper;

    public GrabProducer(@Value("${app.rocketmq.namesrv}") String namesrv,
                        @Value("${app.rocketmq.producer-group}") String producerGroup,
                        ObjectMapper objectMapper) throws Exception {
        this.objectMapper = objectMapper;
        this.producer = new DefaultMQProducer(producerGroup);
        this.producer.setNamesrvAddr(namesrv);
        // 抢单接口对 RT 敏感：发送超时 3s，超时按发送失败处理（回滚预占）
        this.producer.setSendMsgTimeout(3000);
        this.producer.start();
        log.info("RocketMQ 抢单生产者已启动: namesrv={}, group={}", namesrv, producerGroup);
    }

    public SendResult sendGrabMessage(GrabMessage payload) throws Exception {
        Message message = new Message(TOPIC, "GRAB", String.valueOf(payload.getTicketId()),
                objectMapper.writeValueAsBytes(payload));
        // traceId 放用户属性，消费端与死信日志可直接取出，串联整条链路
        message.putUserProperty("traceId", payload.getTraceId() == null ? "" : payload.getTraceId());
        return producer.send(message);
    }

    @PreDestroy
    public void shutdown() {
        producer.shutdown();
    }
}
