package com.itops.ticket.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 建单请求。v3 起 title/description/priority 改为可选：
 * - 普通提单：由 TicketService.create 校验三者必填；
 * - 服务目录提单（catalogId 非空）：按目录 formSchema 校验动态表单，标题/优先级/处理组可由目录默认值生成。
 */
@Data
public class TicketCreateRequest {

    @Size(max = 200, message = "标题长度不能超过 200")
    private String title;

    @Size(max = 5000, message = "问题描述长度不能超过 5000")
    private String description;

    @Min(value = 0, message = "优先级取值 0~3")
    @Max(value = 3, message = "优先级取值 0~3")
    private Integer priority;

    /** 可选：建单时直接指定处理组（不传则等 AI 分类给出建议组） */
    private Long groupId;

    /** 来源：WEB / AI（不传默认 WEB） */
    @Size(max = 16, message = "来源长度不能超过 16")
    private String source;

    /** v3：服务目录项 ID，非空时走动态表单提单 */
    private Long catalogId;

    /** v3：动态表单值，key 对应目录 formSchema 中的字段 key */
    private Map<String, Object> formData;
}
