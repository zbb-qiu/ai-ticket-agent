package com.itops.ticket.dto;

/** 工单关联、子任务与合并请求体 */
public final class TicketRelationDtos {

    private TicketRelationDtos() {
    }

    public record RelationRequest(Long relatedTicketId, Integer relationType) {
    }

    public record ChildRequest(String title, String description, Integer priority, Long handlerId) {
    }

    public record MergeRequest(Long targetTicketId, String remark) {
    }
}
