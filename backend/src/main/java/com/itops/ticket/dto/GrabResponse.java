package com.itops.ticket.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 抢单接口同步返回：此时只完成 Redis 预占，落库由 MQ 消费者异步完成，最终结果走 SSE 推送。
 */
@Data
@AllArgsConstructor
public class GrabResponse {

    private Long ticketId;
    private String message;
    private String traceId;
}
