package com.itops.ticket.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class SlaPolicyRequest {

    @NotBlank(message = "策略名称不能为空")
    @Size(max = 64, message = "名称不能超过 64 字")
    private String name;

    @NotNull(message = "优先级不能为空")
    @Min(value = 0, message = "优先级取值 0~3")
    @Max(value = 3, message = "优先级取值 0~3")
    private Integer priority;

    @NotNull(message = "响应时限不能为空")
    @Min(value = 1, message = "响应时限至少 1 分钟")
    private Integer responseMinutes;

    @NotNull(message = "解决时限不能为空")
    @Min(value = 1, message = "解决时限至少 1 分钟")
    private Integer resolveMinutes;

    private Integer enabled = 1;
}
