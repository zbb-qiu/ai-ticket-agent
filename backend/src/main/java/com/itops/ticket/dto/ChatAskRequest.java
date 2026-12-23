package com.itops.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ChatAskRequest {

    @NotBlank(message = "问题不能为空")
    @Size(max = 4000, message = "问题长度不能超过 4000 字")
    private String question;
}
