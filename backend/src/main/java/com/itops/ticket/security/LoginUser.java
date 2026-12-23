package com.itops.ticket.security;

import com.itops.ticket.enums.Role;
import lombok.Getter;

import java.util.Set;

/**
 * 放入 SecurityContext 的登录用户信息：来自 JWT 载荷，不查库。
 * 权限点（perms）在登录时按角色加载并写入 JWT，接口层用 @PreAuthorize("hasAuthority('xxx')") 校验。
 */
@Getter
public class LoginUser {

    private final Long id;
    private final String username;
    private final Integer role;
    private final Long deptId;
    private final Set<String> perms;

    public LoginUser(Long id, String username, Integer role, Long deptId, Set<String> perms) {
        this.id = id;
        this.username = username;
        this.role = role;
        this.deptId = deptId;
        this.perms = perms == null ? Set.of() : perms;
    }

    public boolean isAdmin() {
        return Integer.valueOf(Role.ADMIN).equals(role);
    }

    public boolean isSupervisor() {
        return Integer.valueOf(Role.SUPERVISOR).equals(role);
    }

    public boolean isEngineer() {
        return Integer.valueOf(Role.ENGINEER).equals(role);
    }

    public boolean isEmployee() {
        return Integer.valueOf(Role.EMPLOYEE).equals(role);
    }

    /** 管理员或主管：拥有全局数据权限与派单/关闭等管理动作 */
    public boolean isManager() {
        return isAdmin() || isSupervisor();
    }

    public boolean hasPerm(String perm) {
        return perms.contains(perm);
    }
}
