package com.itops.ticket.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 工单分类消息生产者：建单事务提交后发送，失败只记日志不影响建单（分类是异步增强，不是主链路）。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class ClassifyProducer {

    public static final String TOPIC = "ticket-classify-topic";

    private final DefaultMQProducer producer;
    private final ObjectMapper objectMapper;

    public ClassifyProducer(@Value("${app.rocketmq.namesrv}") String namesrv, ObjectMapper objectMapper) throws Exception {
        this.objectMapper = objectMapper;
        this.producer = new DefaultMQProducer("ticket-classify-producer");
        this.producer.setNamesrvAddr(namesrv);
        this.producer.setSendMsgTimeout(3000);
        this.producer.start();
        log.info("RocketMQ 工单分类生产者已启动: topic={}", TOPIC);
    }

    public void send(Long ticketId) throws Exception {
        Message message = new Message(TOPIC, "CLASSIFY", String.valueOf(ticketId),
                objectMapper.writeValueAsBytes(new ClassifyMessage(ticketId)));
        producer.send(message);
    }

    @PreDestroy
    public void shutdown() {
        producer.shutdown();
    }
}
