package com.itops.ticket.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/** 转派请求：handlerId 与 groupId 至少传一个 */
@Data
public class TransferRequest {

    private Long handlerId;

    private Long groupId;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
