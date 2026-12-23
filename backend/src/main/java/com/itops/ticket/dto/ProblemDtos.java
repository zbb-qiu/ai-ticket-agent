package com.itops.ticket.dto;

import java.util.List;

/** 问题管理请求体（集中定义，避免为简单入参建大量单文件 DTO） */
public final class ProblemDtos {

    private ProblemDtos() {
    }

    public record CreateRequest(String title, String description, Integer priority, String category) {
    }

    public record UpdateRequest(String title, String description, Integer priority, String category,
                                String rootCause, String workaround, Boolean knownError) {
    }

    public record ResolveRequest(String rootCause, String workaround, Boolean knownError) {
    }

    public record RemarkRequest(String remark) {
    }

    public record LinkRequest(List<Long> ticketIds) {
    }
}
