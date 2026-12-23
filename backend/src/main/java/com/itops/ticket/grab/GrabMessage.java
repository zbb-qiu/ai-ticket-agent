package com.itops.ticket.grab;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 抢单 MQ 消息体（JSON 序列化进 RocketMQ），traceId 用于串联抢单链路日志。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GrabMessage {

    private Long ticketId;
    private Long userId;
    private String traceId;
}
