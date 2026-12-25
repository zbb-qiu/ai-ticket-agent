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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 冒烟测试：认证 + 四角色数据权限 + 工单 v2 全生命周期（0→1→2→3→4）。
 * H2 内存库，不依赖 Docker / MySQL / RocketMQ。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
// 本类断言了「空库下工程师看不到未分组工单」，用独立 H2 库避免受其他测试类残留数据影响（CI 与本地测试执行顺序不同）
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:ticket_agent_stage1;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class Stage1FlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void authAndTicketLifecycle() throws Exception {
        // 未登录访问受保护接口 -> HTTP 401 + 统一返回体
        mockMvc.perform(get("/api/tickets"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40100));

        // 非法 token -> HTTP 401
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer bad.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40100));

        // 自助注册固定为普通员工（报单人），不能自助注册成管理员/工程师
        MvcResult registerResult = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"emp_zhang\",\"password\":\"pass123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.role").value(3))
                .andExpect(jsonPath("$.data.roleName").value("普通员工"))
                .andReturn();
        assertThat(read(registerResult).path("data").path("perms").size()).isGreaterThan(0);

        // 重复注册 -> 业务码 40901
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"emp_zhang\",\"password\":\"pass123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(40901));

        // 密码错误 -> 业务码 40101
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"emp_zhang\",\"password\":\"wrong-pass\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(40101));

        String adminToken = login("admin", "admin123");
        String supervisorToken = login("supervisor", "supervisor123");
        String engineerToken = login("engineer", "engineer123");
        String employeeToken = login("emp_zhang", "pass123");
        long engineerId = userIdOf("engineer", "engineer123");

        // 普通员工创建工单：初始待处理、SLA 正常、已计算截止时间
        MvcResult createResult = mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"VPN 无法连接\",\"description\":\"出差酒店连不上公司 VPN，报错 691\",\"priority\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(0))
                .andExpect(jsonPath("$.data.statusName").value("待处理"))
                .andExpect(jsonPath("$.data.priorityName").value("高"))
                .andExpect(jsonPath("$.data.creatorName").value("emp_zhang"))
                .andExpect(jsonPath("$.data.slaStatus").value(0))
                .andExpect(jsonPath("$.data.dueTime").isNotEmpty())
                .andExpect(jsonPath("$.data.logs.length()").value(1))
                .andExpect(jsonPath("$.data.logs[0].operation").value("CREATE"))
                .andReturn();
        long ticketId = read(createResult).path("data").path("id").asLong();

        // 数据权限：报单人只看自己的（mine）；工程师默认 group 范围且本单未分组 -> 看不到；主管 all -> 看得到
        mockMvc.perform(get("/api/tickets").param("status", "0").param("keyword", "VPN")
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].title").value("VPN 无法连接"));
        mockMvc.perform(get("/api/tickets").header("Authorization", "Bearer " + engineerToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/api/tickets").param("keyword", "VPN")
                        .header("Authorization", "Bearer " + supervisorToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1));

        // 关键词后缀不命中（前缀匹配，避免索引失效）
        mockMvc.perform(get("/api/tickets").param("keyword", "无法连接")
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(jsonPath("$.data.total").value(0));

        // 参数校验：优先级越界 -> 40000
        mockMvc.perform(post("/api/tickets")
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\",\"description\":\"y\",\"priority\":9}"))
                .andExpect(jsonPath("$.code").value(40000));

        // 越权：普通员工没有 ticket:assign 权限点 -> 40300
        mockMvc.perform(post("/api/tickets/{id}/assign", ticketId)
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"handlerId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(40300));

        // 越权：工程师也没有指派权限 -> 40300
        mockMvc.perform(post("/api/tickets/{id}/assign", ticketId)
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"handlerId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(40300));

        // 主管指派给工程师（0→1），写入首次响应时间
        mockMvc.perform(post("/api/tickets/{id}/assign", ticketId)
                        .header("Authorization", "Bearer " + supervisorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"handlerId\":" + engineerId + "}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(1))
                .andExpect(jsonPath("$.data.statusName").value("处理中"))
                .andExpect(jsonPath("$.data.handlerId").value(engineerId))
                .andExpect(jsonPath("$.data.handlerName").value("网络工程师"))
                .andExpect(jsonPath("$.data.firstResponseTime").isNotEmpty())
                .andExpect(jsonPath("$.data.logs.length()").value(2))
                .andExpect(jsonPath("$.data.logs[1].operation").value("ASSIGN"));

        // 处理中的工单不允许修改
        mockMvc.perform(put("/api/tickets/{id}", ticketId)
                        .header("Authorization", "Bearer " + employeeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"改标题\",\"description\":\"改描述\",\"priority\":3}"))
                .andExpect(jsonPath("$.code").value(40001));

        // 跳级流转（1→3 直接验收）不合法
        mockMvc.perform(put("/api/tickets/{id}/status", ticketId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":3}"))
                .andExpect(jsonPath("$.code").value(40001));

        // 处理人提交解决（1→2 待验收）
        mockMvc.perform(post("/api/tickets/{id}/resolve", ticketId)
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remark\":\"已重装 VPN 客户端\"}"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(2))
                .andExpect(jsonPath("$.data.statusName").value("待验收"))
                .andExpect(jsonPath("$.data.resolvedTime").isNotEmpty());

        // 工程师没有验收权限 -> 40300
        mockMvc.perform(post("/api/tickets/{id}/accept", ticketId)
                        .header("Authorization", "Bearer " + engineerToken))
                .andExpect(jsonPath("$.code").value(40300));

        // 报单人验收通过（2→3 已解决）
        mockMvc.perform(post("/api/tickets/{id}/accept", ticketId)
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(3))
                .andExpect(jsonPath("$.data.statusName").value("已解决"))
                .andExpect(jsonPath("$.data.logs.length()").value(4))
                .andExpect(jsonPath("$.data.logs[3].operation").value("ACCEPT"));

        // 报单人关闭（3→4 已关闭）
        mockMvc.perform(post("/api/tickets/{id}/close", ticketId)
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value(4))
                .andExpect(jsonPath("$.data.statusName").value("已关闭"))
                .andExpect(jsonPath("$.data.logs.length()").value(5))
                .andExpect(jsonPath("$.data.logs[4].operation").value("CLOSE"));

        // 终态不可再验收
        mockMvc.perform(post("/api/tickets/{id}/accept", ticketId)
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(jsonPath("$.code").value(40001));

        // 查询不存在的工单
        mockMvc.perform(get("/api/tickets/{id}", 999999)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(40401));

        // /api/auth/me 返回当前用户（含角色、权限点、处理组）
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + employeeToken))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.username").value("emp_zhang"))
                .andExpect(jsonPath("$.data.role").value(3))
                .andExpect(jsonPath("$.data.perms").isArray());
    }

    @Test
    void changePasswordFlow() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"pwd_user\",\"password\":\"pass123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        String token = login("pwd_user", "pass123");

        // 未登录不可改密
        mockMvc.perform(post("/api/auth/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"pass123\",\"newPassword\":\"newpass456\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40100));

        // 原密码错误 -> 40000
        mockMvc.perform(post("/api/auth/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"wrong\",\"newPassword\":\"newpass456\"}"))
                .andExpect(jsonPath("$.code").value(40000));

        // 新密码过短 -> 参数校验 40000
        mockMvc.perform(post("/api/auth/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"pass123\",\"newPassword\":\"123\"}"))
                .andExpect(jsonPath("$.code").value(40000));

        // 新旧密码相同 -> 40000
        mockMvc.perform(post("/api/auth/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"pass123\",\"newPassword\":\"pass123\"}"))
                .andExpect(jsonPath("$.code").value(40000));

        // 正常修改成功
        mockMvc.perform(post("/api/auth/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"pass123\",\"newPassword\":\"newpass456\"}"))
                .andExpect(jsonPath("$.code").value(0));

        // 旧密码失效，新密码可登录
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"pwd_user\",\"password\":\"pass123\"}"))
                .andExpect(jsonPath("$.code").value(40101));
        login("pwd_user", "newpass456");
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        String token = read(result).path("data").path("token").asText();
        assertThat(token).isNotBlank();
        return token;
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
