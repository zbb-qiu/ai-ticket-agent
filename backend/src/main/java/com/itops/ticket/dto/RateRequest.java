package com.itops.ticket.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 满意度评价：1~5 星 + 标签 */
@Data
public class RateRequest {

    @NotNull(message = "评分不能为空")
    @Min(value = 1, message = "评分取值 1~5")
    @Max(value = 5, message = "评分取值 1~5")
    private Integer satisfaction;

    @Size(max = 200, message = "标签长度不能超过 200")
    private String tags;
}
