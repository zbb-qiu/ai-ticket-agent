package com.itops.ticket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * v3.3 工具接口用户态透传鉴权 + 知识缺口上报：
 * 员工 token 只能查自己可见的工单/自己的信息，越权返回 40300；内部 token 保持系统级全量权限。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:ticket_agent_toolauth;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class ToolAuthTest {

    private static final String INTERNAL_TOKEN = "dev-internal-token-change-me";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void toolEndpointsFollowUserScopeAndRecordKbGap() throws Exception {
        register("tool_emp1", "pass123");
        register("tool_emp2", "pass123");
        String emp1 = login("tool_emp1", "pass123");
        String emp2 = login("tool_emp2", "pass123");
        String admin = login("admin", "admin123");
        long emp1Id = userId("tool_emp1", "pass123");
        long adminId = userId("admin", "admin123");

        // emp1 建单
        MvcResult created = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + emp1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"VPN 无法连接\",\"description\":\"报错 691\",\"priority\":2}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        long ticketId = read(created).path("data").path("id").asLong();

        // 1) 内部 token（系统态）可查任意工单
        mockMvc.perform(post("/api/tools/ticket-status")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticketId\":" + ticketId + "}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.ticketId").value(ticketId));

        // 2) 报单人透传 JWT 可查自己的工单
        mockMvc.perform(post("/api/tools/ticket-status")
                        .header("Authorization", "Bearer " + emp1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticketId\":" + ticketId + "}"))
                .andExpect(jsonPath("$.code").value(0));

        // 3) 其他员工透传 JWT 查别人的工单 -> 40300（不能借 Agent 越权）
        mockMvc.perform(post("/api/tools/ticket-status")
                        .header("Authorization", "Bearer " + emp2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticketId\":" + ticketId + "}"))
                .andExpect(jsonPath("$.code").value(40300));

        // 4) 既无用户 JWT 又无内部 token -> 40300
        mockMvc.perform(post("/api/tools/ticket-status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticketId\":" + ticketId + "}"))
                .andExpect(jsonPath("$.code").value(40300));

        // 5) 用户信息：普通员工只能查自己，管理员可查他人
        mockMvc.perform(post("/api/tools/user-info")
                        .header("Authorization", "Bearer " + emp1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + adminId + "}"))
                .andExpect(jsonPath("$.code").value(40300));
        mockMvc.perform(post("/api/tools/user-info")
                        .header("Authorization", "Bearer " + emp1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + emp1Id + "}"))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(post("/api/tools/user-info")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + emp1Id + "}"))
                .andExpect(jsonPath("$.code").value(0));

        // 6) 知识缺口上报：用户态可写，后台 kb:view 可查，普通员工不可查
        mockMvc.perform(post("/api/tools/kb-gap")
                        .header("Authorization", "Bearer " + emp1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"如何申请测试环境的数据库只读账号\",\"score\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        MvcResult gaps = mockMvc.perform(get("/api/kb/gaps")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        assertThat(gaps.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("如何申请测试环境的数据库只读账号");
        mockMvc.perform(get("/api/kb/gaps").header("Authorization", "Bearer " + emp1))
                .andExpect(jsonPath("$.code").value(40300));
    }

    private void register(String username, String password) throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return read(result).path("data").path("token").asText();
    }

    private long userId(String username, String password) throws Exception {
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
