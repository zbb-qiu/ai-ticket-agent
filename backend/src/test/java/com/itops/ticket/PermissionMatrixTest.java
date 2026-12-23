package com.itops.ticket;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 权限矩阵测试：4 角色 × 关键接口，验证 @PreAuthorize 权限点与数据权限生效（越权统一 40300）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PermissionMatrixTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void rolePermissionMatrix() throws Exception {
        String admin = login("admin", "admin123");
        String supervisor = login("supervisor", "supervisor123");
        String engineer = login("engineer", "engineer123");
        String employee = login("employee", "employee123");

        // 用户管理：仅 ADMIN（user:manage）
        expectCode(admin, "/api/admin/users", 0);
        expectCode(supervisor, "/api/admin/users", 40300);
        expectCode(engineer, "/api/admin/users", 40300);
        expectCode(employee, "/api/admin/users", 40300);

        // 角色权限配置：仅 ADMIN（role:manage）
        expectCode(admin, "/api/admin/roles", 0);
        expectCode(supervisor, "/api/admin/roles", 40300);
        expectCode(engineer, "/api/admin/roles", 40300);

        // SLA 策略：ADMIN + SUPERVISOR（sla:manage）
        expectCode(admin, "/api/admin/sla-policies", 0);
        expectCode(supervisor, "/api/admin/sla-policies", 0);
        expectCode(engineer, "/api/admin/sla-policies", 40300);
        expectCode(employee, "/api/admin/sla-policies", 40300);

        // 审计日志：ADMIN + SUPERVISOR（audit:view）
        expectCode(admin, "/api/admin/audit-logs", 0);
        expectCode(supervisor, "/api/admin/audit-logs", 0);
        expectCode(engineer, "/api/admin/audit-logs", 40300);

        // 知识库查看：全角色（kb:view）；维护仅 ADMIN/SUPERVISOR（kb:manage）
        expectCode(employee, "/api/kb/documents", 0);
        expectCode(engineer, "/api/kb/documents", 0);
        org.springframework.mock.web.MockMultipartFile doc = new org.springframework.mock.web.MockMultipartFile(
                "file", "vpn-guide.md", "text/markdown", "# VPN 指南\n重新连接 VPN 客户端".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .multipart("/api/kb/documents").file(doc).header("Authorization", "Bearer " + employee))
                .andExpect(jsonPath("$.code").value(40300));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .multipart("/api/kb/documents").file(doc).header("Authorization", "Bearer " + engineer))
                .andExpect(jsonPath("$.code").value(40300));

        // 抢单池：仅工程师（ticket:grab）
        expectCode(engineer, "/api/tickets/pool", 0);
        expectCode(employee, "/api/tickets/pool", 40300);
        expectCode(supervisor, "/api/tickets/pool", 40300);
        expectCode(admin, "/api/tickets/pool", 40300);

        // 通知中心：本人通知，任意角色可访问
        expectCode(employee, "/api/notifications", 0);
        expectCode(engineer, "/api/notifications/unread-count", 0);

        // 全局搜索：按数据权限返回，员工可搜但只看到自己的工单
        expectCode(employee, "/api/search?keyword=VPN", 0);

        // 统计看板：仅 stats:view（ADMIN/SUPERVISOR）
        mockMvc.perform(get("/api/stats/overview").header("Authorization", "Bearer " + employee))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40300));
    }

    private void expectCode(String token, String url, int expectedCode) throws Exception {
        mockMvc.perform(get(url).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(expectedCode));
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("token").asText();
    }
}
