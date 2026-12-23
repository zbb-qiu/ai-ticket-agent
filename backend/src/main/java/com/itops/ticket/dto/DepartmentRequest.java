package com.itops.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class DepartmentRequest {

    @NotBlank(message = "处理组名称不能为空")
    @Size(max = 64, message = "名称不能超过 64 字")
    private String name;

    @Size(max = 255, message = "描述不能超过 255 字")
    private String description;

    private Long leaderId;

    private Integer enabled = 1;
}
