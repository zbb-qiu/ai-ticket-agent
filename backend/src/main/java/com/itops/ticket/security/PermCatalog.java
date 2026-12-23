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
            new Perm("chat:use", "AI 助手", "ai", "AI 对话与工单 AI 面板"),
            // ---- v3.0 业务扩展 ----
            new Perm("problem:view", "查看问题单", "problem", "问题列表与详情"),
            new Perm("problem:create", "新建问题单", "problem", "创建问题单"),
            new Perm("problem:handle", "处理问题单", "problem", "认领/解决/关闭/关联工单/沉淀知识"),
            new Perm("problem:manage", "管理问题单", "problem", "取消问题单、查看全部问题"),
            new Perm("change:view", "查看变更单", "change", "变更列表与详情"),
            new Perm("change:create", "提交变更单", "change", "创建/编辑/提交/取消自己的变更"),
            new Perm("change:handle", "实施变更", "change", "开始实施与完成变更"),
            new Perm("change:approve", "审批变更", "change", "审批中心入口与审批变更单"),
            new Perm("change:manage", "管理变更单", "change", "查看全部变更、取消任意变更"),
            new Perm("approval:view", "审批中心", "approval", "待我审批/我发起的/审批详情"),
            new Perm("approval:manage", "审批模板管理", "approval", "维护审批模板与节点"),
            new Perm("cmdb:view", "查看配置项", "cmdb", "CMDB 台账、关系与影响分析"),
            new Perm("cmdb:manage", "管理配置项", "cmdb", "配置项与关系增删改"),
            new Perm("catalog:view", "服务目录", "catalog", "浏览服务目录并按模板提单"),
            new Perm("catalog:manage", "管理服务目录", "catalog", "维护目录项与动态表单"),
            new Perm("automation:view", "查看自动化规则", "automation", "规则列表与执行日志"),
            new Perm("automation:manage", "管理自动化规则", "automation", "规则增删改、启停、试运行"),
            new Perm("oncall:view", "查看排班与技能", "oncall", "排班表、今日值班、技能列表"),
            new Perm("oncall:manage", "管理排班", "oncall", "维护值班排班"),
            new Perm("skill:manage", "管理技能", "oncall", "维护用户技能标签"),
            new Perm("ticket:link", "关联/子任务/合并", "ticket", "关联工单、创建子任务、合并重复单"),
            new Perm("kb:review", "知识审核", "kb", "审核工单/问题沉淀的知识草稿")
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
                "ticket:link",
                "kb:view", "kb:manage", "kb:review", "stats:view", "sla:manage", "audit:view",
                "notification:self", "chat:use",
                "problem:view", "problem:create", "problem:handle", "problem:manage",
                "change:view", "change:create", "change:handle", "change:approve",
                "approval:view", "cmdb:view", "cmdb:manage", "catalog:view",
                "automation:view", "oncall:view", "oncall:manage"));
        map.put("ENGINEER", List.of(
                "ticket:create", "ticket:view:self", "ticket:view:group", "ticket:grab",
                "ticket:resolve", "ticket:comment", "ticket:comment:internal",
                "ticket:link",
                "kb:view", "notification:self", "chat:use",
                "problem:view", "problem:create", "problem:handle",
                "change:view", "change:create", "change:handle",
                "approval:view", "cmdb:view", "catalog:view", "oncall:view"));
        map.put("EMPLOYEE", List.of(
                "ticket:create", "ticket:view:self", "ticket:accept", "ticket:reopen",
                "ticket:close", "ticket:comment", "kb:view", "notification:self", "chat:use",
                "catalog:view", "approval:view"));
        return map;
    }
}
