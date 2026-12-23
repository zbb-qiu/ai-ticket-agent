package com.itops.ticket.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class RolePermRequest {

    @NotEmpty(message = "权限点列表不能为空")
    private List<String> perms;
}
