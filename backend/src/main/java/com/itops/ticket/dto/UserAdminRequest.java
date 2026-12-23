package com.itops.ticket.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 管理员创建/编辑用户 */
@Data
public class UserAdminRequest {

    @NotBlank(message = "用户名不能为空")
    @Size(min = 3, max = 50, message = "用户名长度需在 3~50 之间")
    @Pattern(regexp = "^[a-zA-Z0-9_]+$", message = "用户名只能包含字母、数字、下划线")
    private String username;

    /** 创建时必填；编辑时留空表示不修改密码 */
    @Size(min = 6, max = 50, message = "密码长度需在 6~50 之间")
    private String password;

    @Size(max = 64, message = "昵称长度不能超过 64")
    private String nickname;

    @NotNull(message = "角色不能为空")
    @Min(value = 0, message = "角色取值 0~3")
    @Max(value = 3, message = "角色取值 0~3")
    private Integer role;

    private Long deptId;

    @Min(0)
    @Max(1)
    private Integer enabled = 1;
}
