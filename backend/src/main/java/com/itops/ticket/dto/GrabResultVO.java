package com.itops.ticket.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 抢单最终结果（落库成功/失败），通过 SSE 推送给前端。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GrabResultVO {

    private Long ticketId;
    private boolean success;
    private String message;
    private String traceId;
}
