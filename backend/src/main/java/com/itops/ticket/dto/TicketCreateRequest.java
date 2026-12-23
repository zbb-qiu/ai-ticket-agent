package com.itops.ticket.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class TicketCreateRequest {

    @NotBlank(message = "标题不能为空")
    @Size(max = 200, message = "标题长度不能超过 200")
    private String title;

    @NotBlank(message = "问题描述不能为空")
    @Size(max = 5000, message = "问题描述长度不能超过 5000")
    private String description;

    @NotNull(message = "优先级不能为空")
    @Min(value = 0, message = "优先级取值 0~3")
    @Max(value = 3, message = "优先级取值 0~3")
    private Integer priority;

    /** 可选：建单时直接指定处理组（不传则等 AI 分类给出建议组） */
    private Long groupId;

    /** 来源：WEB / AI（不传默认 WEB） */
    @Size(max = 16, message = "来源长度不能超过 16")
    private String source;
}
