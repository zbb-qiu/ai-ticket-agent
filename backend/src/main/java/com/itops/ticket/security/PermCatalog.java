package com.itops.ticket.security;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 权限点目录（与 deploy/migration_v2.sql 保持一致）。
 * 启动时由 DataInitializer 幂等写入 sys_permission / sys_role_permission，
 * 保证空库（含 H2 测试库）也能得到完整的 RBAC 数据。
 */
public final class PermCatalog {

    public record Perm(String code, String name, String module, String description) {
    }

    public static final List<Perm> ALL = List.of(
            new Perm("ticket:create", "提交工单", "ticket", "创建工单"),
            new Perm("ticket:view:self", "查看本人相关工单", "ticket", "我创建的/我处理的"),
            new Perm("ticket:view:group", "查看本组工单", "ticket", "本处理组的工单"),
            new Perm("ticket:view:all", "查看全部工单", "ticket", "全局数据权限"),
            new Perm("ticket:grab", "抢单", "ticket", "从抢单池抢本组待处理工单"),
            new Perm("ticket:assign", "指派工单", "ticket", "指派给工程师或处理组"),
            new Perm("ticket:transfer", "转派工单", "ticket", "转派给其他工程师/组"),
            new Perm("ticket:resolve", "解决工单", "ticket", "处理完成提交验收"),
            new Perm("ticket:accept", "验收工单", "ticket", "报单人验收通过/驳回"),
            new Perm("ticket:reopen", "重开工单", "ticket", "已解决/已关闭工单重开"),
            new Perm("ticket:close", "关闭工单", "ticket", "关闭已解决工单"),
            new Perm("ticket:comment", "发表回复", "ticket", "公开回复"),
            new Perm("ticket:comment:internal", "内部备注", "ticket", "仅内部人员可见的备注"),
            new Perm("ticket:update", "编辑工单", "ticket", "修改标题/描述/优先级"),
            new Perm("kb:view", "查看知识库", "kb", "查看文档列表与使用 RAG"),
            new Perm("kb:manage", "管理知识库", "kb", "上传/启停/重索引/删除文档"),
            new Perm("stats:view", "查看统计", "stats", "统计看板"),
            new Perm("user:manage", "用户与部门管理", "admin", "用户、部门、启停"),
            new Perm("role:manage", "角色权限管理", "admin", "角色权限点配置"),
            new Perm("sla:manage", "SLA 策略管理", "admin", "SLA 策略维护"),
            new Perm("audit:view", "查看审计日志", "admin", "关键操作审计"),
            new Perm("notification:self", "通知中心", "notification", "本人通知"),
            new Perm("chat:use", "AI 助手", "ai", "AI 对话与工单 AI 面板")
    );

    public static final Map<String, List<String>> DEFAULT_ROLE_PERMS = defaultRolePerms();

    private PermCatalog() {
    }

    private static Map<String, List<String>> defaultRolePerms() {
        List<String> all = ALL.stream().map(Perm::code).toList();
        Map<String, List<String>> map = new LinkedHashMap<>();
        map.put("ADMIN", all);
        map.put("SUPERVISOR", List.of(
                "ticket:create", "ticket:view:self", "ticket:view:group", "ticket:view:all",
                "ticket:assign", "ticket:transfer", "ticket:resolve", "ticket:reopen",
                "ticket:close", "ticket:comment", "ticket:comment:internal", "ticket:update",
                "kb:view", "kb:manage", "stats:view", "sla:manage", "audit:view",
                "notification:self", "chat:use"));
        map.put("ENGINEER", List.of(
                "ticket:create", "ticket:view:self", "ticket:view:group", "ticket:grab",
                "ticket:resolve", "ticket:comment", "ticket:comment:internal",
                "kb:view", "notification:self", "chat:use"));
        map.put("EMPLOYEE", List.of(
                "ticket:create", "ticket:view:self", "ticket:accept", "ticket:reopen",
                "ticket:close", "ticket:comment", "kb:view", "notification:self", "chat:use"));
        return map;
    }
}
