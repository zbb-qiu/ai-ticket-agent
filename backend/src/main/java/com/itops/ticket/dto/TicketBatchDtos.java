package com.itops.ticket.dto;

import java.util.List;

/** 批量操作请求体 */
public final class TicketBatchDtos {

    private TicketBatchDtos() {
    }

    /** 批量指派：ids 最多 100 条，handlerId 与 groupId 至少传一个（与单条指派语义一致） */
    public record BatchAssignRequest(List<Long> ids, Long handlerId, Long groupId, String remark) {
    }
}
