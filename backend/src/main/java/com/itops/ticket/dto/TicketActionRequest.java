package com.itops.ticket.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/** 工单动作通用请求体：解决/验收/驳回/关闭/重开/取消的备注 */
@Data
public class TicketActionRequest {

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
