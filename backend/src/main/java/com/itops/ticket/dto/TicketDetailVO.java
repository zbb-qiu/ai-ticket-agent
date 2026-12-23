package com.itops.ticket.dto;

import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
public class TicketDetailVO extends TicketVO {

    /** 处理记录时间线，按时间正序 */
    private List<OperationLogVO> logs;

    /** 附件列表（阶段 2 接入 MinIO 后填充） */
    private List<AttachmentVO> attachments;

    /** v3：服务目录名称（catalogId 非空时填充，便于详情页展示来源） */
    private String catalogName;
}
