package com.itops.ticket.automation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.cache.TicketCache;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.AutomationDtos;
import com.itops.ticket.entity.AutomationLog;
import com.itops.ticket.entity.AutomationRule;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.TicketComment;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.Role;
import com.itops.ticket.mapper.AutomationLogMapper;
import com.itops.ticket.mapper.AutomationRuleMapper;
import com.itops.ticket.mapper.TicketCommentMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.oncall.AutoAssignService;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.service.AuditService;
import com.itops.ticket.service.NotificationService;
import com.itops.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 自动化规则引擎（v3.1-G）：
 * 条件（字段/操作符白名单）全部满足时按 priority 升序执行动作（动作白名单）。
 * 通过 automation_log 唯一键保证「同一规则对同一工单同一事件只执行一次」；
 * 动作执行不会再次发布事件，天然避免递归触发。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutomationService {

    public static final String EVENT_CREATED = "TICKET_CREATED";
    public static final String EVENT_SLA_WARNING = "TICKET_SLA_WARNING";
    public static final String EVENT_RESOLVED = "TICKET_RESOLVED";
    public static final String EVENT_CLOSED = "TICKET_CLOSED";

    private static final Set<String> TRIGGERS = Set.of(EVENT_CREATED, EVENT_SLA_WARNING, EVENT_RESOLVED, EVENT_CLOSED);
    private static final Set<String> FIELDS = Set.of("category", "priority", "source", "status", "groupId",
            "creatorDeptId", "title", "description", "slaStatus");
    private static final Set<String> OPS = Set.of("eq", "ne", "in", "contains", "gte", "lte");
    private static final Set<String> ACTIONS = Set.of("ASSIGN_GROUP", "ASSIGN_USER", "SET_PRIORITY", "SET_CATEGORY",
            "NOTIFY", "ADD_COMMENT", "AUTO_ASSIGN");

    private final AutomationRuleMapper ruleMapper;
    private final AutomationLogMapper logMapper;
    private final TicketMapper ticketMapper;
    private final UserMapper userMapper;
    private final TicketCommentMapper commentMapper;
    private final NotificationService notificationService;
    private final TicketCache ticketCache;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    private final TicketService ticketService;
    private final AutoAssignService autoAssignService;

    // ==================== 规则维护 ====================

    public PageResult<Map<String, Object>> page(String keyword, Integer enabled, int page, int size) {
        LambdaQueryWrapper<AutomationRule> wrapper = new LambdaQueryWrapper<AutomationRule>()
                .like(StringUtils.hasText(keyword), AutomationRule::getName, keyword)
                .eq(enabled != null, AutomationRule::getEnabled, enabled)
                .orderByAsc(AutomationRule::getPriority).orderByAsc(AutomationRule::getId);
        Page<AutomationRule> result = ruleMapper.selectPage(new Page<>(page, size), wrapper);
        List<Map<String, Object>> rows = result.getRecords().stream().map(this::toVo).toList();
        return new PageResult<>(rows, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    @Transactional
    public Map<String, Object> save(Long id, AutomationDtos.RuleRequest req, LoginUser operator) {
        validateRule(req);
        String conditionsJson = writeJson(req.conditions() == null ? List.of() : req.conditions());
        String actionsJson = writeJson(req.actions());
        LocalDateTime now = LocalDateTime.now();
        AutomationRule rule;
        if (id == null) {
            rule = new AutomationRule();
            rule.setCreateTime(now);
        } else {
            rule = requireRule(id);
        }
        rule.setName(req.name().trim());
        rule.setDescription(req.description());
        rule.setTriggerEvent(req.triggerEvent().trim().toUpperCase());
        rule.setConditions(conditionsJson);
        rule.setActions(actionsJson);
        rule.setPriority(req.priority() == null ? 100 : req.priority());
        rule.setEnabled(req.enabled() == null ? 1 : (Boolean.TRUE.equals(req.enabled()) ? 1 : 0));
        rule.setUpdateTime(now);
        if (id == null) {
            ruleMapper.insert(rule);
        } else {
            ruleMapper.updateById(rule);
        }
        auditService.record("AUTOMATION_SAVE", "AUTOMATION", String.valueOf(rule.getId()), "保存自动化规则 " + rule.getName());
        return toVo(rule);
    }

    @Transactional
    public void delete(Long id, LoginUser operator) {
        AutomationRule rule = requireRule(id);
        ruleMapper.deleteById(id);
        auditService.record("AUTOMATION_DELETE", "AUTOMATION", String.valueOf(id), "删除自动化规则 " + rule.getName());
    }

    public void setStatus(Long id, boolean enabled) {
        AutomationRule rule = requireRule(id);
        rule.setEnabled(enabled ? 1 : 0);
        rule.setUpdateTime(LocalDateTime.now());
        ruleMapper.updateById(rule);
    }

    public PageResult<Map<String, Object>> logs(Long ticketId, Long ruleId, int page, int size) {
        LambdaQueryWrapper<AutomationLog> wrapper = new LambdaQueryWrapper<AutomationLog>()
                .eq(ticketId != null, AutomationLog::getTicketId, ticketId)
                .eq(ruleId != null, AutomationLog::getRuleId, ruleId)
                .orderByDesc(AutomationLog::getCreateTime).orderByDesc(AutomationLog::getId);
        Page<AutomationLog> result = logMapper.selectPage(new Page<>(page, size), wrapper);
        List<Map<String, Object>> rows = result.getRecords().stream().map(item -> {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("id", item.getId());
            vo.put("ruleId", item.getRuleId());
            vo.put("ruleName", item.getRuleName());
            vo.put("ticketId", item.getTicketId());
            vo.put("triggerEvent", item.getTriggerEvent());
            vo.put("matched", item.getMatched());
            vo.put("actionResult", item.getActionResult());
            vo.put("success", item.getSuccess());
            vo.put("createTime", item.getCreateTime());
            return vo;
        }).toList();
        return new PageResult<>(rows, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /** 试运行：只判断条件是否匹配，不执行任何动作、不写日志 */
    public Map<String, Object> test(AutomationDtos.TestRequest req) {
        if (req == null || req.ticketId() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "ticketId 不能为空");
        }
        Ticket ticket = ticketMapper.selectById(req.ticketId());
        if (ticket == null) {
            throw new BusinessException(ResultCode.TICKET_NOT_FOUND, "工单不存在");
        }
        List<Map<String, Object>> conditions = req.conditions() == null ? List.of() : req.conditions();
        validateConditions(conditions);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("matched", matches(conditions, ticket));
        vo.put("ticketId", ticket.getId());
        vo.put("title", ticket.getTitle());
        return vo;
    }

    // ==================== 事件执行 ====================

    /**
     * 同步执行事件对应规则；单条规则/动作异常只记日志，不影响业务主流程。
     */
    public void onEvent(String triggerEvent, Long ticketId) {
        if (ticketId == null || !TRIGGERS.contains(triggerEvent)) {
            return;
        }
        List<AutomationRule> rules;
        try {
            rules = ruleMapper.selectList(new LambdaQueryWrapper<AutomationRule>()
                    .eq(AutomationRule::getEnabled, 1)
                    .eq(AutomationRule::getTriggerEvent, triggerEvent)
                    .orderByAsc(AutomationRule::getPriority).orderByAsc(AutomationRule::getId));
        } catch (Exception e) {
            log.warn("加载自动化规则失败: event={}, reason={}", triggerEvent, e.getMessage());
            return;
        }
        for (AutomationRule rule : rules) {
            try {
                runRule(rule, ticketId, triggerEvent);
            } catch (Exception e) {
                log.warn("自动化规则执行异常（不影响主流程）: ruleId={}, ticketId={}, reason={}",
                        rule.getId(), ticketId, e.getMessage());
            }
        }
    }

    private void runRule(AutomationRule rule, Long ticketId, String triggerEvent) {
        // 幂等：同规则同工单同事件已有日志则跳过
        Long executed = logMapper.selectCount(new LambdaQueryWrapper<AutomationLog>()
                .eq(AutomationLog::getRuleId, rule.getId())
                .eq(AutomationLog::getTicketId, ticketId)
                .eq(AutomationLog::getTriggerEvent, triggerEvent));
        if (executed != null && executed > 0) {
            return;
        }
        // 每条规则重新读取工单快照，保证上一条规则的改动对下一条可见
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            return;
        }
        List<Map<String, Object>> conditions = readList(rule.getConditions());
        if (!matches(conditions, ticket)) {
            return;
        }
        List<Map<String, Object>> actions = readList(rule.getActions());
        List<String> results = new ArrayList<>();
        boolean success = true;
        for (Map<String, Object> action : actions) {
            String type = String.valueOf(action.get("type"));
            try {
                results.add(executeAction(rule, ticketId, type, paramsOf(action)));
            } catch (Exception e) {
                success = false;
                results.add(type + "失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        }
        String resultText = String.join("；", results);
        if (resultText.length() > 500) {
            resultText = resultText.substring(0, 500);
        }
        AutomationLog autoLog = new AutomationLog();
        autoLog.setRuleId(rule.getId());
        autoLog.setRuleName(rule.getName());
        autoLog.setTicketId(ticketId);
        autoLog.setTriggerEvent(triggerEvent);
        autoLog.setMatched(1);
        autoLog.setActionResult(resultText);
        autoLog.setSuccess(success ? 1 : 0);
        autoLog.setCreateTime(LocalDateTime.now());
        try {
            logMapper.insert(autoLog);
        } catch (DuplicateKeyException e) {
            // 并发下另一线程已写入同一规则日志，忽略即可
            log.debug("自动化日志已存在: ruleId={}, ticketId={}, event={}", rule.getId(), ticketId, triggerEvent);
        }
    }

    private String executeAction(AutomationRule rule, Long ticketId, String type, Map<String, Object> params) {
        LoginUser system = systemOperator();
        String prefix = "自动化规则「" + rule.getName() + "」";
        switch (type) {
            case "ASSIGN_GROUP" -> {
                Long groupId = longValue(params.get("groupId"));
                if (groupId == null) {
                    throw new BusinessException(ResultCode.BAD_REQUEST, "缺少 groupId");
                }
                ticketService.assign(ticketId, null, groupId, prefix + "指派到处理组", system);
                return "指派到处理组#" + groupId;
            }
            case "ASSIGN_USER" -> {
                Long userId = longValue(params.get("userId"));
                if (userId == null) {
                    throw new BusinessException(ResultCode.BAD_REQUEST, "缺少 userId");
                }
                ticketService.assign(ticketId, userId, null, prefix + "指派给工程师", system);
                return "指派给用户#" + userId;
            }
            case "SET_PRIORITY" -> {
                Integer priority = intValue(params.get("priority"));
                if (priority == null || priority < 0 || priority > 3) {
                    throw new BusinessException(ResultCode.BAD_REQUEST, "priority 取值 0~3");
                }
                ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                        .eq(Ticket::getId, ticketId)
                        .set(Ticket::getPriority, priority)
                        .set(Ticket::getUpdateTime, LocalDateTime.now()));
                ticketCache.evict(ticketId);
                return "优先级改为" + priority;
            }
            case "SET_CATEGORY" -> {
                String category = params.get("category") == null ? null : String.valueOf(params.get("category")).trim();
                if (!StringUtils.hasText(category)) {
                    throw new BusinessException(ResultCode.BAD_REQUEST, "缺少 category");
                }
                ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                        .eq(Ticket::getId, ticketId)
                        .set(Ticket::getCategory, category)
                        .set(Ticket::getUpdateTime, LocalDateTime.now()));
                ticketCache.evict(ticketId);
                return "分类改为" + category;
            }
            case "NOTIFY" -> {
                String title = params.get("title") == null ? "自动化规则通知" : String.valueOf(params.get("title"));
                String content = params.get("content") == null ? prefix + "触发了工单 #" + ticketId : String.valueOf(params.get("content"));
                List<Long> recipients = resolveRecipients(params);
                for (Long userId : recipients) {
                    notificationService.notify(userId, "AUTOMATION", title, content, "TICKET", ticketId);
                }
                return "通知" + recipients.size() + "人";
            }
            case "ADD_COMMENT" -> {
                String content = params.get("content") == null ? prefix : String.valueOf(params.get("content"));
                TicketComment comment = new TicketComment();
                comment.setTicketId(ticketId);
                comment.setUserId(0L);
                comment.setInternal(1);
                comment.setContent(prefix + "：" + content);
                comment.setCreateTime(LocalDateTime.now());
                commentMapper.insert(comment);
                return "追加内部备注";
            }
            case "AUTO_ASSIGN" -> {
                Ticket ticket = ticketMapper.selectById(ticketId);
                if (ticket == null) {
                    throw new BusinessException(ResultCode.TICKET_NOT_FOUND, "工单不存在");
                }
                AutoAssignService.Pick pick = autoAssignService.pick(ticket);
                ticketService.assign(ticketId, pick.userId(), null, prefix + "智能派单：" + pick.reason(), system);
                return "智能派单给" + pick.username() + "（" + pick.reason() + "）";
            }
            default -> throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的动作类型：" + type);
        }
    }

    private List<Long> resolveRecipients(Map<String, Object> params) {
        List<Long> recipients = new ArrayList<>();
        Long userId = longValue(params.get("userId"));
        if (userId != null) {
            recipients.add(userId);
            return recipients;
        }
        Object roleValue = params.get("role");
        if (roleValue == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "NOTIFY 动作需指定 userId 或 role");
        }
        Integer roleCode = roleCodeOf(String.valueOf(roleValue));
        if (roleCode == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的角色：" + roleValue);
        }
        for (User user : userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, roleCode).eq(User::getEnabled, 1))) {
            recipients.add(user.getId());
        }
        return recipients;
    }

    private Integer roleCodeOf(String role) {
        return switch (role.trim().toUpperCase()) {
            case "ADMIN", "0" -> Role.ADMIN;
            case "SUPERVISOR", "1" -> Role.SUPERVISOR;
            case "ENGINEER", "2" -> Role.ENGINEER;
            case "EMPLOYEE", "3" -> Role.EMPLOYEE;
            default -> null;
        };
    }

    // ==================== 条件匹配 ====================

    private boolean matches(List<Map<String, Object>> conditions, Ticket ticket) {
        for (Map<String, Object> condition : conditions) {
            String field = String.valueOf(condition.get("field"));
            String op = String.valueOf(condition.get("op"));
            Object expected = condition.get("value");
            Object actual = fieldValue(ticket, field);
            if (!compare(actual, op, expected)) {
                return false;
            }
        }
        return true;
    }

    private Object fieldValue(Ticket ticket, String field) {
        return switch (field) {
            case "category" -> ticket.getCategory();
            case "priority" -> ticket.getPriority();
            case "source" -> ticket.getSource();
            case "status" -> ticket.getStatus();
            case "groupId" -> ticket.getGroupId();
            case "slaStatus" -> ticket.getSlaStatus();
            case "title" -> ticket.getTitle();
            case "description" -> ticket.getDescription();
            case "creatorDeptId" -> {
                User creator = ticket.getCreatorId() == null ? null : userMapper.selectById(ticket.getCreatorId());
                yield creator == null ? null : creator.getDeptId();
            }
            default -> null;
        };
    }

    private boolean compare(Object actual, String op, Object expected) {
        switch (op) {
            case "eq" -> {
                return looseEquals(actual, expected);
            }
            case "ne" -> {
                return !looseEquals(actual, expected);
            }
            case "in" -> {
                if (!(expected instanceof List<?> list)) {
                    return false;
                }
                return list.stream().anyMatch(item -> looseEquals(actual, item));
            }
            case "contains" -> {
                return actual != null && expected != null
                        && String.valueOf(actual).contains(String.valueOf(expected));
            }
            case "gte" -> {
                return compareNumber(actual, expected) >= 0;
            }
            case "lte" -> {
                return compareNumber(actual, expected) <= 0;
            }
            default -> {
                return false;
            }
        }
    }

    private boolean looseEquals(Object actual, Object expected) {
        if (actual == null || expected == null) {
            return actual == null && expected == null;
        }
        BigDecimal a = decimalOf(actual);
        BigDecimal b = decimalOf(expected);
        if (a != null && b != null) {
            return a.compareTo(b) == 0;
        }
        return String.valueOf(actual).equals(String.valueOf(expected));
    }

    private int compareNumber(Object actual, Object expected) {
        BigDecimal a = decimalOf(actual);
        BigDecimal b = decimalOf(expected);
        if (a == null || b == null) {
            return String.valueOf(actual).compareTo(String.valueOf(expected));
        }
        return a.compareTo(b);
    }

    private BigDecimal decimalOf(Object value) {
        if (value instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ==================== 校验与工具 ====================

    private void validateRule(AutomationDtos.RuleRequest req) {
        if (req == null || !StringUtils.hasText(req.name())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "规则名称不能为空");
        }
        String trigger = req.triggerEvent() == null ? "" : req.triggerEvent().trim().toUpperCase();
        if (!TRIGGERS.contains(trigger)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的触发事件：" + req.triggerEvent());
        }
        validateConditions(req.conditions());
        List<Map<String, Object>> actions = req.actions();
        if (actions == null || actions.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "至少配置一个动作");
        }
        for (Map<String, Object> action : actions) {
            String type = action.get("type") == null ? "" : String.valueOf(action.get("type"));
            if (!ACTIONS.contains(type)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的动作类型：" + type);
            }
            Map<String, Object> params = paramsOf(action);
            switch (type) {
                case "ASSIGN_GROUP" -> requireParam(params, "groupId", "ASSIGN_GROUP 需要 groupId");
                case "ASSIGN_USER" -> requireParam(params, "userId", "ASSIGN_USER 需要 userId");
                case "SET_PRIORITY" -> {
                    Integer priority = intValue(params.get("priority"));
                    if (priority == null || priority < 0 || priority > 3) {
                        throw new BusinessException(ResultCode.BAD_REQUEST, "SET_PRIORITY 的 priority 取值 0~3");
                    }
                }
                case "SET_CATEGORY" -> requireParam(params, "category", "SET_CATEGORY 需要 category");
                case "NOTIFY" -> {
                    if (params.get("userId") == null && params.get("role") == null) {
                        throw new BusinessException(ResultCode.BAD_REQUEST, "NOTIFY 需要 userId 或 role");
                    }
                }
                case "ADD_COMMENT" -> requireParam(params, "content", "ADD_COMMENT 需要 content");
                default -> {
                }
            }
        }
    }

    private void validateConditions(List<Map<String, Object>> conditions) {
        if (conditions == null) {
            return;
        }
        for (Map<String, Object> condition : conditions) {
            String field = condition.get("field") == null ? "" : String.valueOf(condition.get("field"));
            String op = condition.get("op") == null ? "" : String.valueOf(condition.get("op"));
            if (!FIELDS.contains(field)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的条件字段：" + field);
            }
            if (!OPS.contains(op)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的操作符：" + op);
            }
            if (condition.get("value") == null) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "条件缺少 value");
            }
            if ("in".equals(op) && !(condition.get("value") instanceof List<?>)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "in 操作符的 value 必须为数组");
            }
        }
    }

    private void requireParam(Map<String, Object> params, String key, String message) {
        if (params.get(key) == null || String.valueOf(params.get(key)).isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, message);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> paramsOf(Map<String, Object> action) {
        Object params = action.get("params");
        return params instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private Long longValue(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer intValue(Object value) {
        Long v = longValue(value);
        return v == null ? null : v.intValue();
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "条件或动作不是合法 JSON");
        }
    }

    private List<Map<String, Object>> readList(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private AutomationRule requireRule(Long id) {
        AutomationRule rule = ruleMapper.selectById(id);
        if (rule == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "自动化规则不存在");
        }
        return rule;
    }

    private Map<String, Object> toVo(AutomationRule rule) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", rule.getId());
        vo.put("name", rule.getName());
        vo.put("description", rule.getDescription());
        vo.put("triggerEvent", rule.getTriggerEvent());
        vo.put("conditions", readList(rule.getConditions()));
        vo.put("actions", readList(rule.getActions()));
        vo.put("priority", rule.getPriority());
        vo.put("enabled", rule.getEnabled());
        vo.put("createTime", rule.getCreateTime());
        vo.put("updateTime", rule.getUpdateTime());
        return vo;
    }

    private LoginUser systemOperator() {
        return new LoginUser(0L, "自动化规则", Role.ADMIN, null, Set.of());
    }
}
