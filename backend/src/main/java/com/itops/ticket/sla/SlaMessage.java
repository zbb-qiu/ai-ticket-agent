package com.itops.ticket.sla;

/** SLA 延时消息体：level=WARN（到期前 20% 预警）/ BREACH（到期超时升级） */
public record SlaMessage(Long ticketId, String level) {
}
