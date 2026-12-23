package com.itops.ticket.ai;

import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.Result;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.Role;
import com.itops.ticket.enums.TicketPriority;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Agent 可调用的内部工具接口：不走用户 JWT，校验 X-Internal-Token（SecurityConfig 已放行 /api/tools/**）。
 */
@RestController
@RequestMapping("/api/tools")
@RequiredArgsConstructor
public class ToolController {

    private final TicketMapper ticketMapper;
    private final UserMapper userMapper;

    @Value("${app.agent.internal-token}")
    private String internalToken;

    @PostMapping("/ticket-status")
    public Result<Map<String, Object>> ticketStatus(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @RequestBody Map<String, Object> body) {
        checkToken(token);
        Long ticketId = parseId(body.get("ticketId"), "ticketId");
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            throw new BusinessException(ResultCode.TICKET_NOT_FOUND);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ticketId", ticket.getId());
        data.put("title", ticket.getTitle());
        data.put("status", ticket.getStatus());
        data.put("statusName", TicketStatus.descOf(ticket.getStatus()));
        data.put("priorityName", TicketPriority.descOf(ticket.getPriority()));
        data.put("category", ticket.getCategory());
        data.put("handlerId", ticket.getHandlerId());
        data.put("createTime", ticket.getCreateTime());
        return Result.ok(data);
    }

    @PostMapping("/user-info")
    public Result<Map<String, Object>> userInfo(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @RequestBody Map<String, Object> body) {
        checkToken(token);
        Long userId = parseId(body.get("userId"), "userId");
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", user.getId());
        data.put("username", user.getUsername());
        data.put("role", user.getRole());
        data.put("roleName", Role.nameOf(user.getRole()));
        // 不返回 password 等敏感字段
        return Result.ok(data);
    }

    private void checkToken(String token) {
        if (!StringUtils.hasText(token) || !token.equals(internalToken)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "内部接口鉴权失败");
        }
    }

    private Long parseId(Object raw, String field) {
        try {
            return Long.valueOf(String.valueOf(raw));
        } catch (Exception e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, field + " 必须是数字");
        }
    }
}
