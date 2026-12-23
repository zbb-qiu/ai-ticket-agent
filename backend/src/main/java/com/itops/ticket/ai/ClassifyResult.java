package com.itops.ticket.ai;

/**
 * Agent /classify 返回结果。
 */
public record ClassifyResult(String category, Double confidence, String summary, Boolean mock) {
}
