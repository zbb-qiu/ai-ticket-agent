package com.itops.ticket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.automation.AutomationService;
import com.itops.ticket.entity.ApprovalTask;
import com.itops.ticket.mapper.ApprovalTaskMapper;
import com.itops.ticket.ratelimit.RateLimitService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * v3 业务主流程测试（H2 + MockMvc，不依赖 Docker）：
 * 服务目录动态表单、自动化规则、审批+变更、CMDB 成环与影响分析、
 * 工单关联/子任务/合并、智能派单、知识审核草稿、告警 Webhook。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class V3BusinessFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AutomationService automationService;

    @Autowired
    private ApprovalTaskMapper approvalTaskMapper;

    @Autowired
    private RateLimitService rateLimitService;

    @Test
    void serviceCatalogAndAutomationRules() throws Exception {
        String adminToken = login("admin", "admin123");
        String employeeToken = login("emp_catalog", "pass123", true);

        // 1. 管理员创建带必填字段的服务目录项
        MvcResult catalogResult = mockMvc.perform(post("/api/catalog/manage")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"VPN 权限开通\",\"category\":\"网络与 VPN\",\"description\":\"申请 VPN 账号\","
                                + "\"defaultPriority\":2,\"enabled\":true,\"sort\":1,"
                                + "\"formSchema\":[{\"key\":\"reason\",\"label\":\"申请原因\",\"type\":\"text\",\"required\":true},"
                                + "{\"key\":\"days\",\"label\":\"使用天数\",\"type\":\"number\",\"required\":false}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long catalogId = read(catalogResult).path("data").path("id").asLong();

        // 2. 缺必填动态字段被拒
        mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"catalogId\":" + catalogId + ",\"formData\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(40000));

        // 3. 带目录提单：自动带入默认优先级并回填标题/描述
        MvcResult ticketResult = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"catalogId\":" + catalogId + ",\"formData\":{\"reason\":\"出差需要\",\"days\":7}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.priority").value(2))
                .andExpect(jsonPath("$.data.catalogId").value(catalogId))
                .andExpect(jsonPath("$.data.catalogName").value("VPN 权限开通"))
                .andExpect(jsonPath("$.data.title").value(org.hamcrest.Matchers.containsString("VPN 权限开通")))
                .andReturn();
        long catalogTicketId = read(ticketResult).path("data").path("id").asLong();

        // 4. 非法条件字段被拒 40000
        mockMvc.perform(post("/api/automations")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"非法字段规则\",\"triggerEvent\":\"TICKET_CREATED\","
                                + "\"conditions\":[{\"field\":\"hackField\",\"op\":\"eq\",\"value\":1}],"
                                + "\"actions\":[{\"type\":\"SET_PRIORITY\",\"params\":{\"priority\":0}}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(40000));

        // 5. 创建自动化规则：高优先级工单自动降级并追加内部备注
        MvcResult ruleResult = mockMvc.perform(post("/api/automations")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"高优工单自动降级测试\",\"triggerEvent\":\"TICKET_CREATED\","
                                + "\"conditions\":[{\"field\":\"priority\",\"op\":\"gte\",\"value\":3}],"
                                + "\"actions\":[{\"type\":\"SET_PRIORITY\",\"params\":{\"priority\":0}},"
                                + "{\"type\":\"ADD_COMMENT\",\"params\":{\"content\":\"自动化规则已处理\"}}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long ruleId = read(ruleResult).path("data").path("id").asLong();

        // 6. 建一张紧急工单 -> 规则生效（测试环境 MQ 关闭，建单即触发）
        MvcResult urgentResult = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"核心交换机告警\",\"description\":\"紧急故障\",\"priority\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long urgentTicketId = read(urgentResult).path("data").path("id").asLong();
        mockMvc.perform(get("/api/tickets/" + urgentTicketId).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.data.priority").value(0));

        // 7. 执行日志存在，且重复触发不会重复执行（唯一键幂等）
        automationService.onEvent("TICKET_CREATED", urgentTicketId);
        mockMvc.perform(get("/api/automations/logs").param("ticketId", String.valueOf(urgentTicketId))
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].ruleId").value(ruleId))
                .andExpect(jsonPath("$.data.records[0].success").value(1));

        // 8. 试运行：匹配返回 true，不产生副作用
        mockMvc.perform(post("/api/automations/test")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticketId\":" + urgentTicketId + ",\"conditions\":[{\"field\":\"priority\",\"op\":\"eq\",\"value\":0}]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.matched").value(true));

        // 清理规则，避免影响其它用例
        mockMvc.perform(delete("/api/automations/" + ruleId).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0));
        assertThat(catalogTicketId).isPositive();
    }

    @Test
    void approvalAndChangeFlow() throws Exception {
        String adminToken = login("admin", "admin123");

        // 1. 两级审批模板（两级审批人都是管理员）
        MvcResult templateResult = mockMvc.perform(post("/api/approval/templates")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"测试两级变更审批\",\"bizType\":\"CHANGE\",\"description\":\"单测\",\"enabled\":true,"
                                + "\"nodes\":[{\"nodeName\":\"部门负责人\",\"approverType\":\"USER\",\"approverValue\":\"1\"},"
                                + "{\"nodeName\":\"管理员\",\"approverType\":\"USER\",\"approverValue\":\"1\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long templateId = read(templateResult).path("data").path("template").path("id").asLong();

        // 2. 单级模板：普通变更提交应被拒
        MvcResult oneNodeResult = mockMvc.perform(post("/api/approval/templates")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"测试单级模板\",\"bizType\":\"CHANGE\",\"enabled\":true,"
                                + "\"nodes\":[{\"nodeName\":\"管理员\",\"approverType\":\"USER\",\"approverValue\":\"1\"}]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long oneNodeTemplateId = read(oneNodeResult).path("data").path("template").path("id").asLong();

        // 3. 创建普通变更
        MvcResult changeResult = mockMvc.perform(post("/api/changes")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"升级 VPN 网关\",\"description\":\"升级网关固件\",\"changeType\":0,\"riskLevel\":1,"
                                + "\"plan\":\"滚动升级\",\"rollbackPlan\":\"回滚旧版本\","
                                + "\"windowStart\":\"2026-12-25 22:00:00\",\"windowEnd\":\"2026-12-25 23:30:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(0))
                .andReturn();
        long changeId = read(changeResult).path("data").path("id").asLong();

        // 4. 单级模板提交被拒（普通/标准变更必须两级及以上）
        mockMvc.perform(post("/api/changes/" + changeId + "/submit")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":" + oneNodeTemplateId + "}"))
                .andExpect(jsonPath("$.code").value(40000));

        // 5. 两级模板提交 -> 待审批（status=1），审批实例产生 2 个节点
        mockMvc.perform(post("/api/changes/" + changeId + "/submit")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":" + templateId + "}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(1));

        MvcResult detailResult = mockMvc.perform(get("/api/changes/" + changeId).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long instanceId = read(detailResult).path("data").path("approval").path("instance").path("id").asLong();

        // 6. 同一审批人连续同意两次推进两级节点 -> 变更自动变为已批准（status=2）
        mockMvc.perform(post("/api/approvals/" + instanceId + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"一级同意\"}"))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(post("/api/approvals/" + instanceId + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"二级同意\"}"))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(get("/api/changes/" + changeId).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.data.change.status").value(2));

        // 7. 实施 -> 完成（2→3→4）
        mockMvc.perform(post("/api/changes/" + changeId + "/start").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.data.status").value(3));
        mockMvc.perform(post("/api/changes/" + changeId + "/complete")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resultRemark\":\"升级成功\"}"))
                .andExpect(jsonPath("$.data.status").value(4));
    }

    @Test
    void cmdbRelationCycleAndImpact() throws Exception {
        String adminToken = login("admin", "admin123");

        MvcResult ciA = mockMvc.perform(post("/api/cmdb")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"核心交换机A\",\"ciType\":\"NETWORK\",\"env\":0,\"status\":0}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long ciAId = read(ciA).path("data").path("id").asLong();

        MvcResult ciB = mockMvc.perform(post("/api/cmdb")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"OA 应用B\",\"ciType\":\"APP\",\"env\":0,\"status\":0}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long ciBId = read(ciB).path("data").path("id").asLong();

        // A 依赖 B（source=A -> target=B）
        mockMvc.perform(post("/api/cmdb/" + ciAId + "/relations")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetCiId\":" + ciBId + ",\"relationType\":0}"))
                .andExpect(jsonPath("$.code").value(0));

        // B 依赖 A 会成环，应被拒 40006
        mockMvc.perform(post("/api/cmdb/" + ciBId + "/relations")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetCiId\":" + ciAId + ",\"relationType\":0}"))
                .andExpect(jsonPath("$.code").value(40006));

        // B 的影响分析应包含上游 A（根节点为 B，且至少两个节点）
        mockMvc.perform(get("/api/cmdb/" + ciBId + "/impact").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.rootId").value(ciBId))
                .andExpect(jsonPath("$.data.nodes.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)));

        // 有关联关系的 CI 不允许删除，返回 40904
        mockMvc.perform(delete("/api/cmdb/" + ciAId).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(40904));
    }

    @Test
    void ticketRelationsMergeAutoAssignAndKbReview() throws Exception {
        String adminToken = login("admin", "admin123");
        String employeeToken = login("emp_rel", "pass123", true);

        long t1 = createTicket(employeeToken, "主工单-邮箱无法登录", 2);
        long t2 = createTicket(employeeToken, "重复工单-邮箱无法登录", 2);

        // 1. 关联
        mockMvc.perform(post("/api/tickets/" + t1 + "/relations")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"relatedTicketId\":" + t2 + ",\"relationType\":0}"))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(get("/api/tickets/" + t1 + "/relations").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.data.relations.length()").value(1));

        // 2. 子任务继承父单报单人与处理组
        mockMvc.perform(post("/api/tickets/" + t1 + "/children")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"子任务-重置邮箱密码\",\"description\":\"重置后通知用户\",\"priority\":1}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.parentId").value(t1));

        // 3. 合并：t2 合并到 t1 后，对 t2 指派返回 40001
        mockMvc.perform(post("/api/tickets/" + t2 + "/merge")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetTicketId\":" + t1 + ",\"remark\":\"同一故障\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(4))
                .andExpect(jsonPath("$.data.mergeIntoId").value(t1));
        mockMvc.perform(post("/api/tickets/" + t2 + "/assign")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupId\":1}"))
                .andExpect(jsonPath("$.code").value(40001));

        // 4. 智能派单：给 engineer 配置技能与今日值班，再创建本组工单触发派单
        long engineerId = userIdOf("engineer", "engineer123");
        MvcResult skillsResult = mockMvc.perform(get("/api/skills").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long networkDeptId = 0;
        for (JsonNode node : read(skillsResult).path("data")) {
            if (node.path("userId").asLong() == engineerId) {
                networkDeptId = node.path("deptId").asLong();
            }
        }
        assertThat(networkDeptId).isPositive();
        mockMvc.perform(put("/api/skills/" + engineerId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"skills\":[{\"skillCode\":\"NETWORK\",\"skillName\":\"网络\",\"level\":3}]}"))
                .andExpect(jsonPath("$.code").value(0));
        String today = LocalDate.now().toString();
        MvcResult scheduleResult = mockMvc.perform(post("/api/oncall")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deptId\":" + networkDeptId + ",\"startDate\":\"" + today + "\",\"endDate\":\"" + today
                                + "\",\"primaryUserId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long scheduleId = read(scheduleResult).path("data").path("id").asLong();
        // 同组同日期再次排班 -> 40905 重叠
        mockMvc.perform(post("/api/oncall")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deptId\":" + networkDeptId + ",\"startDate\":\"" + today + "\",\"endDate\":\"" + today
                                + "\",\"primaryUserId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(40905));

        MvcResult groupTicket = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"智能派单测试\",\"description\":\"网络故障\",\"priority\":2,\"groupId\":" + networkDeptId + "}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long groupTicketId = read(groupTicket).path("data").path("id").asLong();
        mockMvc.perform(post("/api/tickets/" + groupTicketId + "/auto-assign").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.handlerId").value(engineerId))
                .andExpect(jsonPath("$.data.reason").value(org.hamcrest.Matchers.containsString("值班")));
        mockMvc.perform(delete("/api/oncall/" + scheduleId).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0));

        // 5. 沉淀知识草稿 -> 待审核列表可见 -> 审核通过（Agent 未启动时会失败，这里只验证草稿生成与列表过滤）
        mockMvc.perform(post("/api/tickets/" + t1 + "/to-kb").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.reviewStatus").value(0));
        mockMvc.perform(get("/api/kb/drafts").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data[?(@.sourceType == 'TICKET')]").exists());
    }

    @Test
    void alertWebhookDedupeAndResolve() throws Exception {
        String token = "dev-webhook-token-change-me";
        String body = "{\"status\":\"firing\",\"alerts\":[{\"labels\":{\"alertname\":\"HighCPU\",\"severity\":\"critical\",\"instance\":\"oa-app-09\"},"
                + "\"annotations\":{\"summary\":\"CPU 持续超过 90%\",\"description\":\"实例 oa-app-09 CPU 95%\"},"
                + "\"startsAt\":\"2026-12-23T10:00:00+08:00\"}]}";

        // 错误 token 被拒
        mockMvc.perform(post("/api/webhooks/alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Webhook-Token", "wrong-token")
                        .content(body))
                .andExpect(jsonPath("$.code").value(40300));

        // 首次 firing 建单
        mockMvc.perform(post("/api/webhooks/alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Webhook-Token", token)
                        .content(body))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.created").value(1));

        // 再次 firing 不重复建单，追加评论
        mockMvc.perform(post("/api/webhooks/alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Webhook-Token", token)
                        .content(body))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.created").value(0))
                .andExpect(jsonPath("$.data.commented").value(1));

        // resolved 追加恢复评论并自动关单
        String resolved = "{\"status\":\"resolved\",\"alerts\":[{\"labels\":{\"alertname\":\"HighCPU\",\"severity\":\"critical\",\"instance\":\"oa-app-09\"},"
                + "\"annotations\":{\"summary\":\"CPU 已恢复\"}}]}";
        mockMvc.perform(post("/api/webhooks/alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Webhook-Token", token)
                        .content(resolved))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.commented").value(1))
                .andExpect(jsonPath("$.data.closed").value(1));

        // 自动关单后工单状态为已关闭（4）
        String adminToken = login("admin", "admin123");
        mockMvc.perform(get("/api/tickets").param("keyword", "HighCPU").param("status", "4")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1));

        // 签名模式：HMAC-SHA256(secret, timestamp + "." + body)
        String secret = "dev-webhook-secret-change-me";
        String ts = String.valueOf(System.currentTimeMillis() / 1000);
        String sigBody = "{\"status\":\"firing\",\"alerts\":[{\"labels\":{\"alertname\":\"DiskFull\",\"severity\":\"warning\",\"instance\":\"db-01\"},"
                + "\"annotations\":{\"summary\":\"磁盘使用率 95%\"}}]}";
        // 错误签名被拒
        mockMvc.perform(post("/api/webhooks/alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Webhook-Signature", "sha256=bad")
                        .header("X-Webhook-Timestamp", ts)
                        .content(sigBody))
                .andExpect(jsonPath("$.code").value(40300));
        // 过期时间戳（1 小时前）被拒，防重放
        String oldTs = String.valueOf(System.currentTimeMillis() / 1000 - 3600);
        mockMvc.perform(post("/api/webhooks/alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Webhook-Signature", "sha256=" + hmacHex(secret, oldTs + "." + sigBody))
                        .header("X-Webhook-Timestamp", oldTs)
                        .content(sigBody))
                .andExpect(jsonPath("$.code").value(40300));
        // 正确签名通过并建单
        mockMvc.perform(post("/api/webhooks/alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Webhook-Signature", "sha256=" + hmacHex(secret, ts + "." + sigBody))
                        .header("X-Webhook-Timestamp", ts)
                        .content(sigBody))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.created").value(1));
    }

    @Test
    void changeWindowConflictDetection() throws Exception {
        String adminToken = login("admin", "admin123");

        // 1. 准备：一个配置项 + 两级审批模板
        MvcResult ciRes = mockMvc.perform(post("/api/cmdb")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"变更冲突测试库\",\"ciType\":\"DB\",\"env\":0,\"status\":0}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long ciId = read(ciRes).path("data").path("id").asLong();
        MvcResult tplRes = mockMvc.perform(post("/api/approval/templates")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"变更冲突测试模板\",\"bizType\":\"CHANGE\",\"enabled\":true,"
                                + "\"nodes\":[{\"nodeName\":\"负责人\",\"approverType\":\"USER\",\"approverValue\":\"1\"},"
                                + "{\"nodeName\":\"管理员\",\"approverType\":\"USER\",\"approverValue\":\"1\"}]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long templateId = read(tplRes).path("data").path("template").path("id").asLong();

        // 2. 变更 A 提交审批成功（待审批状态占用窗口）
        long changeA = createChange(adminToken, "变更A-升级数据库", ciId, "2027-01-10 22:00:00", "2027-01-10 23:00:00");
        mockMvc.perform(post("/api/changes/" + changeA + "/submit")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":" + templateId + "}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(1));

        // 3. 变更 B 同配置项、窗口重叠 -> 40906
        long changeB = createChange(adminToken, "变更B-重叠窗口", ciId, "2027-01-10 22:30:00", "2027-01-10 23:30:00");
        mockMvc.perform(post("/api/changes/" + changeB + "/submit")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":" + templateId + "}"))
                .andExpect(jsonPath("$.code").value(40906));

        // 4. 变更 C 同配置项、窗口首尾相接（半开区间不算重叠）-> 允许提交
        long changeC = createChange(adminToken, "变更C-相邻窗口", ciId, "2027-01-10 23:00:00", "2027-01-11 00:00:00");
        mockMvc.perform(post("/api/changes/" + changeC + "/submit")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":" + templateId + "}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(1));

        // 5. 未设置变更窗口 -> 40000
        long changeD = createChange(adminToken, "变更D-未设窗口", ciId, null, null);
        mockMvc.perform(post("/api/changes/" + changeD + "/submit")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":" + templateId + "}"))
                .andExpect(jsonPath("$.code").value(40000));

        // 6. 变更日历返回范围内变更（A、B、C）
        mockMvc.perform(get("/api/changes/calendar")
                        .header("Authorization", "Bearer " + adminToken)
                        .param("start", "2027-01-10 00:00:00")
                        .param("end", "2027-01-11 23:59:59"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(3));
    }

    @Test
    void serviceCatalogApprovalFlow() throws Exception {
        String adminToken = login("admin", "admin123");
        String employeeToken = login("employee", "employee123");
        String engineerToken = login("engineer", "engineer123");
        long engineerId = userIdOf("engineer", "engineer123");

        // 1. SERVICE_REQUEST 审批模板（单节点管理员）
        MvcResult tplRes = mockMvc.perform(post("/api/approval/templates")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"服务申请审批模板\",\"bizType\":\"SERVICE_REQUEST\",\"enabled\":true,"
                                + "\"nodes\":[{\"nodeName\":\"服务台审批\",\"approverType\":\"USER\",\"approverValue\":\"1\"}]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long templateId = read(tplRes).path("data").path("template").path("id").asLong();

        // 2. 服务目录绑定审批模板
        MvcResult catRes = mockMvc.perform(post("/api/catalog/manage")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"权限开通申请\",\"category\":\"账号权限\",\"description\":\"需审批\","
                                + "\"formSchema\":[{\"key\":\"reason\",\"label\":\"申请原因\",\"type\":\"text\",\"required\":true}],"
                                + "\"defaultPriority\":1,\"approvalTemplateId\":" + templateId + ",\"enabled\":true}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.approvalTemplateId").value(templateId))
                .andReturn();
        long catalogId = read(catRes).path("data").path("id").asLong();

        // 3. 员工按目录提单 -> 生成审批实例，工单处于审批中
        MvcResult createRes = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"catalogId\":" + catalogId + ",\"formData\":{\"reason\":\"新员工入职\"},\"source\":\"WEB\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.approvalStatus").value(1))
                .andExpect(jsonPath("$.data.approvalInstanceId").isNumber())
                .andReturn();
        JsonNode created = read(createRes).path("data");
        long ticketId = created.path("id").asLong();
        long instanceId = created.path("approvalInstanceId").asLong();

        // 4. 审批中：不可指派、不进入抢单池
        mockMvc.perform(post("/api/tickets/" + ticketId + "/assign")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"handlerId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(40000));
        mockMvc.perform(get("/api/tickets/pool").param("keyword", "权限开通申请")
                        .header("Authorization", "Bearer " + engineerToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(0));

        // 5. 审批通过 -> approvalStatus 归 0，进入抢单池
        mockMvc.perform(post("/api/approvals/" + instanceId + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"同意开通\"}"))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(get("/api/tickets/" + ticketId).header("Authorization", "Bearer " + employeeToken))
                .andExpect(jsonPath("$.data.approvalStatus").value(0))
                .andExpect(jsonPath("$.data.status").value(0));
        mockMvc.perform(get("/api/tickets/pool").param("keyword", "权限开通申请")
                        .header("Authorization", "Bearer " + engineerToken))
                .andExpect(jsonPath("$.data.total").value(1));

        // 6. 驳回路径：第二张申请被驳回 -> 工单自动取消（status=4，approvalStatus=2）
        MvcResult createRes2 = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"catalogId\":" + catalogId + ",\"formData\":{\"reason\":\"测试驳回\"},\"source\":\"WEB\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        JsonNode created2 = read(createRes2).path("data");
        long ticketId2 = created2.path("id").asLong();
        long instanceId2 = created2.path("approvalInstanceId").asLong();
        mockMvc.perform(post("/api/approvals/" + instanceId2 + "/reject")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"材料不全\"}"))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(get("/api/tickets/" + ticketId2).header("Authorization", "Bearer " + employeeToken))
                .andExpect(jsonPath("$.data.approvalStatus").value(2))
                .andExpect(jsonPath("$.data.status").value(4));
    }

    @Test
    void permissionChangeTakesEffectImmediately() throws Exception {
        String adminToken = login("admin", "admin123");
        String employeeToken = login("employee", "employee123");
        long engineerId = userIdOf("engineer", "engineer123");

        // 1. 变更前：员工无 ticket:assign 权限，指派被拒 40300
        long ticketId = createTicket(employeeToken, "权限实时生效测试工单", 1);
        mockMvc.perform(post("/api/tickets/" + ticketId + "/assign")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"handlerId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(40300));

        // 2. 管理员给 EMPLOYEE 角色增加 ticket:assign 权限
        MvcResult meRes = mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + employeeToken))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        List<String> originalPerms = new ArrayList<>();
        read(meRes).path("data").path("perms").forEach(n -> originalPerms.add(n.asText()));
        List<String> granted = new ArrayList<>(originalPerms);
        granted.add("ticket:assign");
        mockMvc.perform(put("/api/admin/roles/EMPLOYEE/permissions")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("perms", granted))))
                .andExpect(jsonPath("$.code").value(0));

        // 3. 不重新登录，复用旧 token：过滤器发现权限版本变化 -> 回源刷新权限 -> 指派成功
        mockMvc.perform(post("/api/tickets/" + ticketId + "/assign")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"handlerId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.handlerId").value(engineerId));

        // 4. 恢复权限：旧 token 的权限被回收，再次指派被拒
        mockMvc.perform(put("/api/admin/roles/EMPLOYEE/permissions")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("perms", originalPerms))))
                .andExpect(jsonPath("$.code").value(0));
        long ticketId2 = createTicket(employeeToken, "权限回收测试工单", 1);
        mockMvc.perform(post("/api/tickets/" + ticketId2 + "/assign")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"handlerId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(40300));
    }

    @Test
    void batchAssignPartialSuccess() throws Exception {
        String adminToken = login("admin", "admin123");
        String supervisorToken = login("supervisor", "supervisor123");
        String employeeToken = login("employee", "employee123");
        long engineerId = userIdOf("engineer", "engineer123");

        long okTicket = createTicket(employeeToken, "批量指派可成功工单", 1);
        long closedTicket = createTicket(employeeToken, "批量指派已取消工单", 1);
        mockMvc.perform(post("/api/tickets/" + closedTicket + "/close")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remark\":\"取消\"}"))
                .andExpect(jsonPath("$.code").value(0));

        // 普通员工无 ticket:assign 权限 -> 40300
        mockMvc.perform(post("/api/tickets/batch-assign")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[" + okTicket + "],\"handlerId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(40300));

        // 主管批量指派：1 条成功、2 条失败（已关闭 + 不存在），部分成功不影响其他
        mockMvc.perform(post("/api/tickets/batch-assign")
                        .header("Authorization", "Bearer " + supervisorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[" + okTicket + "," + closedTicket + ",999999],\"handlerId\":" + engineerId
                                + ",\"remark\":\"批量指派\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.success").value(1))
                .andExpect(jsonPath("$.data.failed").value(2))
                .andExpect(jsonPath("$.data.results[0].success").value(true))
                .andExpect(jsonPath("$.data.results[1].success").value(false))
                .andExpect(jsonPath("$.data.results[2].success").value(false));

        mockMvc.perform(get("/api/tickets/" + okTicket).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.handlerId").value(engineerId));
    }

    @Test
    void rateLimitSlidingWindowFallback() {
        // 测试环境 cache.enabled=false，走本地固定窗口降级实现
        String key = "ut:rate:" + System.nanoTime();
        assertThat(rateLimitService.tryAcquire(key, 2, 60)).isTrue();
        assertThat(rateLimitService.tryAcquire(key, 2, 60)).isTrue();
        assertThat(rateLimitService.tryAcquire(key, 2, 60)).isFalse();
        // 不同 key 互不影响
        assertThat(rateLimitService.tryAcquire(key + ":other", 1, 60)).isTrue();
    }

    @Test
    void approvalTimeoutRemindAndAutoApprove() throws Exception {
        String adminToken = login("admin", "admin123");

        // 1. 两级模板：第一节点超时催办，第二节点超时自动通过
        MvcResult tplRes = mockMvc.perform(post("/api/approval/templates")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"超时治理测试模板\",\"bizType\":\"CHANGE\",\"enabled\":true,\"nodes\":["
                                + "{\"nodeName\":\"主管审批\",\"approverType\":\"USER\",\"approverValue\":\"1\",\"timeoutMinutes\":1,\"timeoutAction\":\"REMIND\"},"
                                + "{\"nodeName\":\"管理员审批\",\"approverType\":\"USER\",\"approverValue\":\"1\",\"timeoutMinutes\":1,\"timeoutAction\":\"AUTO_APPROVE\"}]}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.nodes[0].timeoutMinutes").value(1))
                .andExpect(jsonPath("$.data.nodes[0].timeoutAction").value("REMIND"))
                .andExpect(jsonPath("$.data.nodes[1].timeoutAction").value("AUTO_APPROVE"))
                .andReturn();
        long templateId = read(tplRes).path("data").path("template").path("id").asLong();

        // 2. 提交变更生成审批实例与第一节点任务
        long changeId = createChange(adminToken, "审批超时测试变更", null, "2027-02-01 10:00:00", "2027-02-01 11:00:00");
        mockMvc.perform(post("/api/changes/" + changeId + "/submit")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":" + templateId + "}"))
                .andExpect(jsonPath("$.code").value(0));
        MvcResult detailRes = mockMvc.perform(get("/api/changes/" + changeId).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long instanceId = read(detailRes).path("data").path("approval").path("instance").path("id").asLong();

        // 3. 回拨第一节点任务截止时间模拟超时 -> 扫描触发催办
        ApprovalTask node1 = pendingTask(instanceId, 1);
        node1.setDeadline(LocalDateTime.now().minusMinutes(1));
        approvalTaskMapper.updateById(node1);
        mockMvc.perform(post("/api/approvals/scan-timeout").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.reminded").value(1))
                .andExpect(jsonPath("$.data.approved").value(0));
        // 重复扫描不重复催办（reminded 条件更新幂等）
        mockMvc.perform(post("/api/approvals/scan-timeout").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.reminded").value(0));
        assertThat(approvalTaskMapper.selectById(node1.getId()).getReminded()).isEqualTo(1);

        // 4. 人工通过第一节点 -> 生成第二节点任务
        mockMvc.perform(post("/api/approvals/" + instanceId + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"一级同意\"}"))
                .andExpect(jsonPath("$.code").value(0));

        // 5. 回拨第二节点截止时间 -> 扫描触发自动通过，实例结束并回调变更变为已批准
        ApprovalTask node2 = pendingTask(instanceId, 2);
        node2.setDeadline(LocalDateTime.now().minusMinutes(1));
        approvalTaskMapper.updateById(node2);
        mockMvc.perform(post("/api/approvals/scan-timeout").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.approved").value(1));
        mockMvc.perform(get("/api/changes/" + changeId).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.data.change.status").value(2));
        mockMvc.perform(get("/api/approvals/" + instanceId).header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.data.instance.status").value(1));
    }

    private ApprovalTask pendingTask(long instanceId, int nodeNo) {
        List<ApprovalTask> tasks = approvalTaskMapper.selectList(new LambdaQueryWrapper<ApprovalTask>()
                .eq(ApprovalTask::getInstanceId, instanceId)
                .eq(ApprovalTask::getNodeNo, nodeNo)
                .eq(ApprovalTask::getStatus, 0));
        assertThat(tasks).isNotEmpty();
        return tasks.get(0);
    }

    // ==================== 工具方法 ====================

    private String hmacHex(String secret, String data) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return java.util.HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    private long createChange(String token, String title, Long ciId, String start, String end) throws Exception {
        StringBuilder json = new StringBuilder("{\"title\":\"" + title + "\",\"description\":\"变更冲突测试\",\"changeType\":0,\"riskLevel\":1");
        if (start != null) {
            json.append(",\"windowStart\":\"").append(start).append("\",\"windowEnd\":\"").append(end).append("\"");
        }
        if (ciId != null) {
            json.append(",\"ciIds\":[").append(ciId).append("]");
        }
        json.append("}");
        MvcResult result = mockMvc.perform(post("/api/changes")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return read(result).path("data").path("id").asLong();
    }

    private long createTicket(String token, String title, int priority) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"description\":\"测试描述\",\"priority\":" + priority + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return read(result).path("data").path("id").asLong();
    }

    private String login(String username, String password) throws Exception {
        return login(username, password, false);
    }

    private String login(String username, String password, boolean register) throws Exception {
        if (register) {
            mockMvc.perform(post("/api/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
        }
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return read(result).path("data").path("token").asText();
    }

    private long userIdOf(String username, String password) throws Exception {
        String token = login(username, password);
        MvcResult result = mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return read(result).path("data").path("id").asLong();
    }

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
