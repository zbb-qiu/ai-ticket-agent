package com.itops.ticket.enums;

/**
 * 角色常量（v2.0 四角色）：
 * 0 系统管理员 / 1 服务台主管 / 2 工程师 / 3 普通员工（报单人）
 * 与 sys_role 表 code 一一对应，权限点见 sys_role_permission。
 */
public final class Role {

    public static final int ADMIN = 0;
    public static final int SUPERVISOR = 1;
    public static final int ENGINEER = 2;
    public static final int EMPLOYEE = 3;

    private Role() {
    }

    public static String nameOf(Integer role) {
        if (role == null) {
            return "未知";
        }
        return switch (role) {
            case ADMIN -> "系统管理员";
            case SUPERVISOR -> "服务台主管";
            case ENGINEER -> "工程师";
            case EMPLOYEE -> "普通员工";
            default -> "未知";
        };
    }

    /** 角色码：与 sys_role.code / sys_role_permission.role_code 对应 */
    public static String codeOf(Integer role) {
        if (role == null) {
            return null;
        }
        return switch (role) {
            case ADMIN -> "ADMIN";
            case SUPERVISOR -> "SUPERVISOR";
            case ENGINEER -> "ENGINEER";
            case EMPLOYEE -> "EMPLOYEE";
            default -> null;
        };
    }

    public static boolean isValid(Integer role) {
        return role != null && role >= ADMIN && role <= EMPLOYEE;
    }
}
