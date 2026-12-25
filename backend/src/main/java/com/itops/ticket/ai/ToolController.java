package com.itops.ticket.ai;

import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.Result;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.entity.KbGap;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.Role;
import com.itops.ticket.enums.TicketPriority;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.mapper.KbGapMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Agent 可调用的内部工具接口（SecurityConfig 放行 /api/tools/**，由本类自行鉴权）。
 *
 * 双模式鉴权（用户态透传，最小权限）：
 * 1. 用户态：Agent 透传当前登录用户的 Authorization: Bearer <JWT>，JWT 过滤器解析出 LoginUser，
 *    这里按该用户的角色与数据范围校验（员工只能查自己可见的工单/自己的信息），防止 Agent 越权；
 * 2. 系统态：无用户 JWT 时回退 X-Internal-Token（仅系统内部调用/离线脚本），拥有全量查询权限。
 */
@RestController
@RequestMapping("/api/tools")
@RequiredArgsConstructor
public class ToolController {

    private final TicketMapper ticketMapper;
    private final UserMapper userMapper;
    private final KbGapMapper kbGapMapper;
    private final TicketService ticketService;

    @Value("${app.agent.internal-token}")
    private String internalToken;

    @PostMapping("/ticket-status")
    public Result<Map<String, Object>> ticketStatus(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @RequestBody Map<String, Object> body) {
        boolean internal = isInternal(token);
        LoginUser user = currentUserOrNull();
        assertCaller(internal, user);
        Long ticketId = parseId(body.get("ticketId"), "ticketId");
        // 用户态走与业务接口一致的数据权限校验（报单人/处理人/管理员/主管可见）
        Ticket ticket = internal ? ticketMapper.selectById(ticketId) : ticketService.requireVisibleTicket(ticketId, user);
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
        boolean internal = isInternal(token);
        LoginUser user = currentUserOrNull();
        assertCaller(internal, user);
        Long userId = parseId(body.get("userId"), "userId");
        if (!internal && !user.isManager() && !user.getId().equals(userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只能查询本人信息");
        }
        User target = userMapper.selectById(userId);
        if (target == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", target.getId());
        data.put("username", target.getUsername());
        data.put("role", target.getRole());
        data.put("roleName", Role.nameOf(target.getRole()));
        // 不返回 password 等敏感字段
        return Result.ok(data);
    }

    /** 知识缺口上报：检索未命中/低置信度时由 Agent 调用，供后台运营补文档 */
    @PostMapping("/kb-gap")
    public Result<Map<String, Object>> kbGap(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @RequestBody Map<String, Object> body) {
        boolean internal = isInternal(token);
        LoginUser user = currentUserOrNull();
        assertCaller(internal, user);
        String question = body.get("question") == null ? "" : String.valueOf(body.get("question")).trim();
        if (!StringUtils.hasText(question)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "question 不能为空");
        }
        if (question.length() > 500) {
            question = question.substring(0, 500);
        }
        KbGap gap = new KbGap();
        gap.setQuestion(question);
        gap.setScore(parseScore(body.get("score")));
        gap.setUserId(user == null ? null : user.getId());
        gap.setResolved(0);
        gap.setCreateTime(LocalDateTime.now());
        kbGapMapper.insert(gap);
        return Result.ok(Map.of("id", gap.getId()));
    }

    private void assertCaller(boolean internal, LoginUser user) {
        if (!internal && user == null) {
            throw new BusinessException(ResultCode.FORBIDDEN, "工具接口鉴权失败");
        }
    }

    private boolean isInternal(String token) {
        return StringUtils.hasText(token) && token.equals(internalToken);
    }

    private LoginUser currentUserOrNull() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof LoginUser loginUser) {
            return loginUser;
        }
        return null;
    }

    private Double parseScore(Object raw) {
        try {
            double value = raw == null ? 0.0 : Double.parseDouble(String.valueOf(raw));
            // 相关度归一到 [0,1]，避免异常值撑爆 DECIMAL(6,4)
            return Math.max(0.0, Math.min(1.0, value));
        } catch (Exception e) {
            return 0.0;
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
