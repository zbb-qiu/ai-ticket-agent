package com.itops.ticket.webhook;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.itops.ticket.cache.TicketCache;
import com.itops.ticket.dto.TicketCreateRequest;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.TicketComment;
import com.itops.ticket.entity.User;
import com.itops.ticket.mapper.TicketCommentMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 告警 Webhook 处理（v3.1-J + v3.2）：兼容 Alertmanager 简化结构。
 * alert_key = alertname|instance：firing 时未关闭工单已存在则追加评论不重复建单；
 * resolved 时追加恢复评论，并按 app.webhook.auto-close 自动关闭对应工单（默认开启）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebhookService {

    private static final int MAX_ALERTS = 20;

    private final TicketService ticketService;
    private final TicketMapper ticketMapper;
    private final TicketCommentMapper commentMapper;
    private final UserMapper userMapper;
    private final TicketCache ticketCache;

    @Value("${app.webhook.system-user-id:1}")
    private Long systemUserId;

    @Value("${app.webhook.auto-close:true}")
    private boolean autoClose;

    @SuppressWarnings("unchecked")
    public Map<String, Object> handleAlerts(Map<String, Object> body) {
        int created = 0;
        int commented = 0;
        int skipped = 0;
        int closed = 0;
        String status = body == null || body.get("status") == null ? "firing" : String.valueOf(body.get("status")).trim().toLowerCase();
        Object rawAlerts = body == null ? null : body.get("alerts");
        if (!(rawAlerts instanceof List<?> alerts) || alerts.isEmpty()) {
            throw new com.itops.ticket.common.BusinessException(com.itops.ticket.common.ResultCode.BAD_REQUEST,
                    "alerts 不能为空");
        }
        int total = alerts.size();
        int limit = Math.min(total, MAX_ALERTS);
        // 超出 20 条的告警直接截断并计入 skipped，避免一次请求打爆数据库
        skipped += total - limit;
        LoginUser system = systemOperator();
        for (int i = 0; i < limit; i++) {
            if (!(alerts.get(i) instanceof Map<?, ?> alertRaw)) {
                skipped++;
                continue;
            }
            Map<String, Object> alert = (Map<String, Object>) alertRaw;
            Map<String, Object> labels = mapOf(alert.get("labels"));
            Map<String, Object> annotations = mapOf(alert.get("annotations"));
            String alertName = textOf(labels.get("alertname"), "UnknownAlert");
            String instance = textOf(labels.get("instance"), "-");
            String alertKey = alertName + "|" + instance;
            String summary = textOf(annotations.get("summary"), alertName);
            Ticket open = findOpenByAlertKey(alertKey);
            if ("resolved".equals(status)) {
                if (open == null) {
                    skipped++;
                } else {
                    appendComment(open.getId(), system.getId(), "告警已恢复：" + summary);
                    if (autoClose && ticketService.autoCloseByAlert(open.getId(), "告警已恢复，系统自动关闭工单", system)) {
                        closed++;
                    }
                    commented++;
                }
                continue;
            }
            if (open != null) {
                // 同一告警持续触发：不重复建单，追加评论保留现场
                appendComment(open.getId(), system.getId(), "告警再次触发：" + summary);
                commented++;
                continue;
            }
            String severity = textOf(labels.get("severity"), "info").toLowerCase();
            int priority = switch (severity) {
                case "critical" -> 3;
                case "warning" -> 2;
                default -> 1;
            };
            TicketCreateRequest req = new TicketCreateRequest();
            String title = alertName + " " + instance;
            req.setTitle(title.length() > 200 ? title.substring(0, 200) : title);
            req.setDescription(buildDescription(alertName, instance, summary, annotations, labels, alert));
            req.setPriority(priority);
            req.setSource("ALERT");
            Long ticketId = ticketService.create(req, system).getId();
            // 建单后再回写 alert_key，保证同 key 的后续告警能命中未关闭工单
            ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                    .eq(Ticket::getId, ticketId)
                    .set(Ticket::getAlertKey, alertKey));
            ticketCache.evict(ticketId);
            created++;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("created", created);
        result.put("commented", commented);
        result.put("skipped", skipped);
        result.put("closed", closed);
        log.info("告警 Webhook 处理完成: status={}, created={}, commented={}, skipped={}, closed={}",
                status, created, commented, skipped, closed);
        return result;
    }

    private Ticket findOpenByAlertKey(String alertKey) {
        return ticketMapper.selectOne(new LambdaQueryWrapper<Ticket>()
                .eq(Ticket::getAlertKey, alertKey)
                .ne(Ticket::getStatus, 4)
                .orderByDesc(Ticket::getId)
                .last("LIMIT 1"));
    }

    private void appendComment(Long ticketId, Long userId, String content) {
        TicketComment comment = new TicketComment();
        comment.setTicketId(ticketId);
        comment.setUserId(userId);
        comment.setInternal(0);
        comment.setContent(content);
        comment.setCreateTime(LocalDateTime.now());
        commentMapper.insert(comment);
        ticketCache.evict(ticketId);
    }

    private String buildDescription(String alertName, String instance, String summary,
                                    Map<String, Object> annotations, Map<String, Object> labels,
                                    Map<String, Object> alert) {
        StringBuilder sb = new StringBuilder();
        sb.append("监控告警自动建单\n")
                .append("告警名称：").append(alertName).append("\n")
                .append("实例：").append(instance).append("\n")
                .append("摘要：").append(summary).append("\n");
        if (annotations.get("description") != null) {
            sb.append("详情：").append(annotations.get("description")).append("\n");
        }
        if (alert.get("startsAt") != null) {
            sb.append("触发时间：").append(alert.get("startsAt")).append("\n");
        }
        if (!labels.isEmpty()) {
            sb.append("标签：").append(labels).append("\n");
        }
        return sb.toString();
    }

    private LoginUser systemOperator() {
        Long id = systemUserId == null ? 1L : systemUserId;
        User user = userMapper.selectById(id);
        if (user == null) {
            return new LoginUser(id, "alert-bot", 0, null, Set.of());
        }
        return new LoginUser(user.getId(), user.getUsername(), user.getRole(), user.getDeptId(), Set.of());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapOf(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private String textOf(Object value, String fallback) {
        return value == null || !StringUtils.hasText(String.valueOf(value)) ? fallback : String.valueOf(value).trim();
    }
}
