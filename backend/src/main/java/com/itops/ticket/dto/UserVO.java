package com.itops.ticket.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Set;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserVO {

    private Long id;
    private String username;
    private String nickname;
    private Integer role;
    private String roleName;
    private Long deptId;
    private String deptName;
    private Integer enabled;
    /** 权限点列表：前端按钮/菜单显隐用，安全仍由后端 @PreAuthorize 保证 */
    private Set<String> perms;
}
