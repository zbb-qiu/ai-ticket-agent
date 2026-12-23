package com.itops.ticket.sla;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * SLA 延时消息生产者：利用 RocketMQ 18 个延时级别（1s~2h）在预警/到期时刻投递。
 * 超过 2h 的延时先投到最大级别，消费端判断未到期后按剩余时间重投，形成链式延时。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class SlaDelayProducer {

    public static final String TOPIC = "ticket-sla-topic";

    /** RocketMQ 默认延时级别对应秒数，下标+1 即 delayTimeLevel */
    private static final long[] LEVEL_SECONDS = {1, 5, 10, 30, 60, 120, 180, 240, 300, 360, 420, 480, 540, 600, 1200, 1800, 3600, 7200};

    private final DefaultMQProducer producer;
    private final ObjectMapper objectMapper;

    public SlaDelayProducer(@Value("${app.rocketmq.namesrv}") String namesrv, ObjectMapper objectMapper) throws Exception {
        this.objectMapper = objectMapper;
        this.producer = new DefaultMQProducer("ticket-sla-producer");
        this.producer.setNamesrvAddr(namesrv);
        this.producer.setSendMsgTimeout(3000);
        this.producer.start();
        log.info("RocketMQ SLA 延时消息生产者已启动: topic={}", TOPIC);
    }

    public void send(Long ticketId, String level, long delayMillis) throws Exception {
        Message message = new Message(TOPIC, level, String.valueOf(ticketId),
                objectMapper.writeValueAsBytes(new SlaMessage(ticketId, level)));
        message.setDelayTimeLevel(delayLevelFor(delayMillis));
        producer.send(message);
    }

    public static int delayLevelFor(long delayMillis) {
        long seconds = Math.max(1, (delayMillis + 999) / 1000);
        for (int i = 0; i < LEVEL_SECONDS.length; i++) {
            if (seconds <= LEVEL_SECONDS[i]) {
                return i + 1;
            }
        }
        return LEVEL_SECONDS.length;
    }

    @PreDestroy
    public void shutdown() {
        producer.shutdown();
    }
}
