package com.itops.ticket.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class TicketStatusRequest {

    /** 目标状态：v2 为 0 待处理 / 1 处理中 / 2 待验收 / 3 已解决 / 4 已关闭 */
    @NotNull(message = "目标状态不能为空")
    @Min(value = 0, message = "目标状态取值 0~4")
    @Max(value = 4, message = "目标状态取值 0~4")
    private Integer targetStatus;

    /** 指派/转派时的处理人 */
    private Long handlerId;

    /** 指派到处理组（与 handlerId 二选一） */
    private Long groupId;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
