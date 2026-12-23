package com.itops.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CommentRequest {

    @NotBlank(message = "回复内容不能为空")
    @Size(max = 2000, message = "回复内容不能超过 2000 字")
    private String content;

    /** true=内部备注（仅内部人员可见），需要 ticket:comment:internal 权限 */
    private Boolean internal = false;
}
