package com.itops.ticket.ai;

/**
 * 工单分类事件（ticket-classify-topic）：建单事务提交后异步投递，消费端调 Agent 分类并回写 ticket.category。
 */
public record ClassifyMessage(Long ticketId) {
}
