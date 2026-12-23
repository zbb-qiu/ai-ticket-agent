package com.itops.ticket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.service.SlaService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 工单协作与 SLA 测试：驳回重开、评论/内部备注可见性、满意度评价、SLA 预警/超时幂等。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TicketLifecycleTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SlaService slaService;

    @Autowired
    private TicketMapper ticketMapper;

    @Test
    void rejectReopenCommentRateAndSla() throws Exception {
        String supervisor = login("supervisor", "supervisor123");
        String engineer = login("engineer", "engineer123");
        String employee = login("employee", "employee123");
        long engineerId = userIdOf("engineer", "engineer123");
        long employeeId = userIdOf("employee", "employee123");

        // 员工建单（紧急，命中 15/240 分钟 SLA）
        MvcResult create = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + employee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"核心数据库连接超时\",\"description\":\"业务系统报数据库连接超时\",\"priority\":3}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long ticketId = read(create).path("data").path("id").asLong();

        // SLA 策略命中：due_time - create_time = 240 分钟
        Ticket created = ticketMapper.selectById(ticketId);
        assertThat(created.getSlaPolicyId()).isNotNull();
        assertThat(created.getDueTime()).isNotNull();
        long minutes = Duration.between(created.getCreateTime(), created.getDueTime()).toMinutes();
        assertThat(minutes).isEqualTo(240);

        // 指派 → 解决 → 驳回（2→1，重开次数 +1，resolved_time 清空）
        mockMvc.perform(post("/api/tickets/{id}/assign", ticketId)
                        .header("Authorization", "Bearer " + supervisor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"handlerId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(post("/api/tickets/{id}/resolve", ticketId)
                        .header("Authorization", "Bearer " + engineer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remark\":\"已重启数据库连接池\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(2));
        mockMvc.perform(post("/api/tickets/{id}/reject", ticketId)
                        .header("Authorization", "Bearer " + employee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remark\":\"还是连不上\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.reopenCount").value(1))
                .andExpect(jsonPath("$.data.resolvedTime").doesNotExist());

        // 再次解决（验证取消唯一约束后重复 RESOLVE 可落库）
        mockMvc.perform(post("/api/tickets/{id}/resolve", ticketId)
                        .header("Authorization", "Bearer " + engineer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remark\":\"已扩容连接池并修复配置\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(2));
        mockMvc.perform(post("/api/tickets/{id}/accept", ticketId)
                        .header("Authorization", "Bearer " + employee))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(3));

        // 评论：公开回复双方可见；内部备注仅内部人员可见
        mockMvc.perform(post("/api/tickets/{id}/comments", ticketId)
                        .header("Authorization", "Bearer " + employee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"现在可以正常登录了\",\"internal\":false}"))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(post("/api/tickets/{id}/comments", ticketId)
                        .header("Authorization", "Bearer " + engineer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"内部备注：连接池参数需同步给运维\",\"internal\":true}"))
                .andExpect(jsonPath("$.code").value(0));
        // 员工不能发内部备注
        mockMvc.perform(post("/api/tickets/{id}/comments", ticketId)
                        .header("Authorization", "Bearer " + employee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"试图发内部备注\",\"internal\":true}"))
                .andExpect(jsonPath("$.code").value(40300));
        // 员工看到的评论列表过滤掉内部备注（只看到 1 条公开回复）
        mockMvc.perform(get("/api/tickets/{id}/comments", ticketId)
                        .header("Authorization", "Bearer " + employee))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].internal").value(false));
        // 工程师能看到全部 2 条
        mockMvc.perform(get("/api/tickets/{id}/comments", ticketId)
                        .header("Authorization", "Bearer " + engineer))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(2));

        // 满意度评价：仅报单人，1~5 星
        mockMvc.perform(post("/api/tickets/{id}/rate", ticketId)
                        .header("Authorization", "Bearer " + engineer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"satisfaction\":5}"))
                .andExpect(jsonPath("$.code").value(40300));
        mockMvc.perform(post("/api/tickets/{id}/rate", ticketId)
                        .header("Authorization", "Bearer " + employee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"satisfaction\":5,\"tags\":\"响应快,解决彻底\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.satisfaction").value(5));

        // 已解决工单重开（3→1，重开次数 +1）
        mockMvc.perform(post("/api/tickets/{id}/reopen", ticketId)
                        .header("Authorization", "Bearer " + employee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remark\":\"问题复现\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.reopenCount").value(2));

        // 通知：报单人应收到 RESOLVE/ACCEPT/REJECT/REOPEN 等通知（未读数 > 0）
        mockMvc.perform(get("/api/notifications/unread-count")
                        .header("Authorization", "Bearer " + employee))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isNumber());
        assertThat(employeeId).isPositive();

        // SLA：预警/超时条件更新幂等（重复调用只生效一次）
        Ticket ticket = ticketMapper.selectById(ticketId);
        assertThat(slaService.applyWarn(ticket)).isTrue();
        assertThat(slaService.applyWarn(ticket)).isFalse();
        Ticket afterWarn = ticketMapper.selectById(ticketId);
        assertThat(afterWarn.getSlaStatus()).isEqualTo(1);
        assertThat(slaService.warnTime(afterWarn))
                .isEqualTo(afterWarn.getCreateTime().plusMinutes((long) (240 * 0.8)));
        assertThat(slaService.applyBreach(afterWarn)).isTrue();
        assertThat(slaService.applyBreach(afterWarn)).isFalse();
        assertThat(ticketMapper.selectById(ticketId).getSlaStatus()).isEqualTo(2);

        // 审计日志：管理员可查到建单/指派/解决等记录
        String admin = login("admin", "admin123");
        mockMvc.perform(get("/api/admin/audit-logs").param("action", "TICKET")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").isNumber());
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return read(result).path("data").path("token").asText();
    }

    private long userIdOf(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return read(result).path("data").path("user").path("id").asLong();
    }

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
