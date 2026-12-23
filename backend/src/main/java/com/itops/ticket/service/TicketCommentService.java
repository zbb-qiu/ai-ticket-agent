package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.CommentRequest;
import com.itops.ticket.dto.CommentVO;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.TicketComment;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.Role;
import com.itops.ticket.mapper.TicketCommentMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.LoginUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 工单评论：公开回复（报单人与内部人员可见）与内部备注（仅内部人员可见，接口层过滤）。
 * 评论触发通知，支持 @用户名 提及。
 */
@Service
@RequiredArgsConstructor
public class TicketCommentService {

    private static final Pattern MENTION_PATTERN = Pattern.compile("@([a-zA-Z0-9_]{3,50})");

    private final TicketCommentMapper commentMapper;
    private final UserMapper userMapper;
    private final TicketService ticketService;
    private final NotificationService notificationService;
    private final AuditService auditService;

    public List<CommentVO> list(Long ticketId, LoginUser operator) {
        ticketService.requireVisibleTicket(ticketId, operator);
        boolean canSeeInternal = canSeeInternal(operator);
        List<TicketComment> comments = commentMapper.selectList(new LambdaQueryWrapper<TicketComment>()
                .eq(TicketComment::getTicketId, ticketId)
                .eq(!canSeeInternal, TicketComment::getInternal, 0)
                .orderByAsc(TicketComment::getCreateTime)
                .orderByAsc(TicketComment::getId));
        Set<Long> userIds = comments.stream().map(TicketComment::getUserId).collect(Collectors.toSet());
        Map<Long, User> users = userIds.isEmpty() ? Map.of() : userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, u -> u));
        return comments.stream().map(c -> toVO(c, users.get(c.getUserId()))).toList();
    }

    @Transactional
    public CommentVO add(Long ticketId, CommentRequest request, LoginUser operator) {
        Ticket ticket = ticketService.requireVisibleTicket(ticketId, operator);
        boolean internal = Boolean.TRUE.equals(request.getInternal());
        if (internal && !operator.hasPerm("ticket:comment:internal")) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权发表内部备注");
        }
        TicketComment comment = new TicketComment();
        comment.setTicketId(ticketId);
        comment.setUserId(operator.getId());
        comment.setInternal(internal ? 1 : 0);
        comment.setContent(request.getContent().trim());
        comment.setCreateTime(LocalDateTime.now());
        commentMapper.insert(comment);

        // 通知：公开回复通知报单人 + 处理人；内部备注只通知处理人（避免向报单人泄露内部备注）
        Set<Long> recipients = new LinkedHashSet<>();
        if (!internal) {
            recipients.add(ticket.getCreatorId());
        }
        recipients.add(ticket.getHandlerId());
        recipients.remove(operator.getId());
        recipients.remove(null);
        String title = internal ? "工单有新的内部备注" : "工单有新回复";
        String content = "工单 #" + ticketId + "「" + ticket.getTitle() + "」：" + truncate(comment.getContent(), 100);
        for (Long userId : recipients) {
            notificationService.notify(userId, "COMMENT", title, content, "TICKET", ticketId);
        }
        handleMentions(ticket, comment, operator, internal);
        auditService.record("TICKET_COMMENT", "TICKET", String.valueOf(ticketId), internal ? "内部备注" : "公开回复");
        return toVO(comment, userMapper.selectById(operator.getId()));
    }

    /** 解析 @用户名：内部备注只提醒内部人员，避免 @普通员工 造成信息泄露 */
    private void handleMentions(Ticket ticket, TicketComment comment, LoginUser operator, boolean internal) {
        Matcher matcher = MENTION_PATTERN.matcher(comment.getContent());
        Set<String> names = new HashSet<>();
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        if (names.isEmpty()) {
            return;
        }
        List<User> users = userMapper.selectList(new LambdaQueryWrapper<User>().in(User::getUsername, names));
        for (User user : users) {
            if (user.getId().equals(operator.getId())) {
                continue;
            }
            boolean staff = !Integer.valueOf(Role.EMPLOYEE).equals(user.getRole());
            if (internal && !staff) {
                continue;
            }
            notificationService.notify(user.getId(), "MENTION", "有人在工单中提到了你",
                    operator.getUsername() + " 在工单 #" + ticket.getId() + " 中提到了你：" + truncate(comment.getContent(), 100),
                    "TICKET", ticket.getId());
        }
    }

    private boolean canSeeInternal(LoginUser operator) {
        return operator.isManager() || operator.isEngineer() || operator.hasPerm("ticket:comment:internal");
    }

    private CommentVO toVO(TicketComment comment, User user) {
        CommentVO vo = new CommentVO();
        vo.setId(comment.getId());
        vo.setTicketId(comment.getTicketId());
        vo.setUserId(comment.getUserId());
        if (user != null) {
            vo.setUsername(user.getUsername());
            vo.setNickname(user.getNickname());
            vo.setRole(user.getRole());
            vo.setRoleName(Role.nameOf(user.getRole()));
        }
        vo.setInternal(Integer.valueOf(1).equals(comment.getInternal()));
        vo.setContent(comment.getContent());
        vo.setCreateTime(comment.getCreateTime());
        return vo;
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
