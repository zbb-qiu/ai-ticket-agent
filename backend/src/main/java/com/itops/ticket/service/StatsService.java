package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.entity.Department;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.TicketPriority;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.mapper.DepartmentMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 统计看板：SQL 聚合 + 进程内 60s 短缓存（单实例部署足够；多实例可换 Redis）。
 * 工单写操作后调用 evict() 主动失效，保证看板数字及时。
 */
@Service
@RequiredArgsConstructor
public class StatsService {

    private static final long TTL_MILLIS = 60_000L;
    private static final int MAX_EXPORT_ROWS = 5000;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TicketMapper ticketMapper;
    private final UserMapper userMapper;
    private final DepartmentMapper departmentMapper;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public Map<String, Object> overview() {
        return cached("overview", this::buildOverview);
    }

    public List<Map<String, Object>> trend(int days) {
        int safeDays = Math.max(1, Math.min(days, 90));
        return cached("trend:" + safeDays, () -> buildTrend(safeDays));
    }

    public List<Map<String, Object>> categoryDist() {
        return cached("category", () -> ticketMapper.selectCategoryDist().stream()
                .map(row -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", str(row, "name"));
                    item.put("value", num(row, "value"));
                    return item;
                }).toList());
    }

    public List<Map<String, Object>> priorityDist() {
        return cached("priority", () -> ticketMapper.selectPriorityDist().stream()
                .map(row -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    int priority = (int) num(row, "name");
                    item.put("name", TicketPriority.descOf(priority));
                    item.put("priority", priority);
                    item.put("value", num(row, "value"));
                    return item;
                }).toList());
    }

    public List<Map<String, Object>> workload() {
        return cached("workload", () -> ticketMapper.selectWorkload().stream()
                .map(row -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("userId", num(row, "userId"));
                    item.put("username", str(row, "username"));
                    item.put("total", num(row, "total"));
                    item.put("resolved", num(row, "resolved"));
                    item.put("avgMinutes", row.get(normalizeKey(row, "avgMinutes")));
                    item.put("avgSatisfaction", row.get(normalizeKey(row, "avgSatisfaction")));
                    return item;
                }).toList());
    }

    /** 满意度分析（v3.1-K）：在 Java 侧聚合，避免依赖 MySQL 专有函数，H2 测试也可运行 */
    public Map<String, Object> csat(String from, String to, String groupBy) {
        LocalDate end = parseDate(to, LocalDate.now());
        LocalDate start = parseDate(from, end.minusDays(29));
        if (end.isBefore(start)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "结束日期不能早于开始日期");
        }
        String group = "user".equalsIgnoreCase(groupBy) ? "user" : "group";
        List<Ticket> rated = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
                .isNotNull(Ticket::getSatisfaction)
                .ge(Ticket::getCreateTime, start.atStartOfDay())
                .lt(Ticket::getCreateTime, end.plusDays(1).atStartOfDay()));
        long total = rated.size();
        long sum = rated.stream().mapToLong(t -> t.getSatisfaction() == null ? 0 : t.getSatisfaction()).sum();
        long good = rated.stream().filter(t -> t.getSatisfaction() != null && t.getSatisfaction() >= 4).count();
        long[] distribution = new long[5];
        for (Ticket t : rated) {
            Integer score = t.getSatisfaction();
            if (score != null && score >= 1 && score <= 5) {
                distribution[score - 1]++;
            }
        }
        Map<Long, String> names = group.equals("user")
                ? loadUserNames(rated.stream().map(Ticket::getHandlerId).collect(Collectors.toSet()))
                : loadDeptNames(rated.stream().map(Ticket::getGroupId).collect(Collectors.toSet()));
        Map<Long, long[]> grouped = new LinkedHashMap<>();
        for (Ticket t : rated) {
            Long key = group.equals("user") ? t.getHandlerId() : t.getGroupId();
            if (key == null) {
                continue;
            }
            long[] agg = grouped.computeIfAbsent(key, k -> new long[]{0, 0});
            agg[0]++;
            agg[1] += t.getSatisfaction() == null ? 0 : t.getSatisfaction();
        }
        List<Map<String, Object>> rows = grouped.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<Long, long[]> e) -> e.getValue()[0]).reversed())
                .map(e -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("name", names.getOrDefault(e.getKey(), (group.equals("user") ? "用户#" : "处理组#") + e.getKey()));
                    row.put("count", e.getValue()[0]);
                    row.put("avgScore", round2((double) e.getValue()[1] / e.getValue()[0]));
                    return row;
                }).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("avgScore", total == 0 ? 0.0 : round2((double) sum / total));
        result.put("goodRate", total == 0 ? 0.0 : round((double) good / total));
        List<Long> dist = new ArrayList<>();
        for (long count : distribution) {
            dist.add(count);
        }
        result.put("distribution", dist);
        result.put("rows", rows);
        return result;
    }

    /** 导出工单 CSV（UTF-8 BOM），单次最多 5000 行 */
    public String exportTickets(Integer status, Integer priority, Long groupId, String from, String to) {
        LocalDate end = parseDate(to, null);
        LocalDate start = parseDate(from, null);
        LambdaQueryWrapper<Ticket> wrapper = new LambdaQueryWrapper<Ticket>()
                .eq(status != null, Ticket::getStatus, status)
                .eq(priority != null, Ticket::getPriority, priority)
                .eq(groupId != null, Ticket::getGroupId, groupId)
                .ge(start != null, Ticket::getCreateTime, start == null ? null : start.atStartOfDay())
                .lt(end != null, Ticket::getCreateTime, end == null ? null : end.plusDays(1).atStartOfDay())
                .orderByDesc(Ticket::getCreateTime).orderByDesc(Ticket::getId)
                .last("LIMIT " + (MAX_EXPORT_ROWS + 1));
        List<Ticket> tickets = ticketMapper.selectList(wrapper);
        if (tickets.size() > MAX_EXPORT_ROWS) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "导出数据超过 " + MAX_EXPORT_ROWS + " 行，请缩小筛选范围");
        }
        Map<Long, String> deptNames = loadDeptNames(tickets.stream().map(Ticket::getGroupId).collect(Collectors.toSet()));
        Map<Long, String> userNames = loadUserNames(tickets.stream().map(Ticket::getHandlerId).collect(Collectors.toSet()));
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("工单ID,标题,优先级,状态,分类,处理组,处理人,创建时间,解决时间,满意度\n");
        for (Ticket t : tickets) {
            sb.append(t.getId()).append(',')
                    .append(csv(t.getTitle())).append(',')
                    .append(csv(TicketPriority.descOf(t.getPriority()))).append(',')
                    .append(csv(TicketStatus.descOf(t.getStatus()))).append(',')
                    .append(csv(t.getCategory())).append(',')
                    .append(csv(t.getGroupId() == null ? null : deptNames.get(t.getGroupId()))).append(',')
                    .append(csv(t.getHandlerId() == null ? null : userNames.get(t.getHandlerId()))).append(',')
                    .append(csv(t.getCreateTime() == null ? null : t.getCreateTime().format(TIME_FMT))).append(',')
                    .append(csv(t.getResolvedTime() == null ? null : t.getResolvedTime().format(TIME_FMT))).append(',')
                    .append(t.getSatisfaction() == null ? "" : t.getSatisfaction())
                    .append('\n');
        }
        return sb.toString();
    }

    private LocalDate parseDate(String text, LocalDate fallback) {
        if (!StringUtils.hasText(text)) {
            return fallback;
        }
        try {
            String value = text.trim();
            return LocalDate.parse(value.length() > 10 ? value.substring(0, 10) : value);
        } catch (DateTimeParseException e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "日期格式应为 yyyy-MM-dd");
        }
    }

    private Map<Long, String> loadDeptNames(java.util.Collection<Long> ids) {
        java.util.Set<Long> distinct = ids.stream().filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        if (distinct.isEmpty()) {
            return Map.of();
        }
        return departmentMapper.selectByIds(distinct).stream().collect(Collectors.toMap(Department::getId, Department::getName));
    }

    private Map<Long, String> loadUserNames(java.util.Collection<Long> ids) {
        java.util.Set<Long> distinct = ids.stream().filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        if (distinct.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectByIds(distinct).stream()
                .collect(Collectors.toMap(User::getId, u -> StringUtils.hasText(u.getNickname()) ? u.getNickname() : u.getUsername()));
    }

    /** CSV 字段转义：含逗号、引号、换行时用双引号包裹并把引号翻倍 */
    private String csv(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private double round2(double value) {
        return Math.round(value * 100) / 100.0;
    }

    public void evict() {
        cache.clear();
    }

    private Map<String, Object> buildOverview() {
        Map<String, Object> raw = ticketMapper.selectOverview();
        long total = (long) num(raw, "total");
        long resolved = (long) num(raw, "resolved");
        long closed = (long) num(raw, "closed");
        long breach = (long) num(raw, "slaBreach");
        long sourceAi = (long) num(raw, "sourceAi");
        long finished = resolved + closed;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("todayNew", num(raw, "todayNew"));
        result.put("pending", num(raw, "pending"));
        result.put("processing", num(raw, "processing"));
        result.put("waitingAccept", num(raw, "waitingAccept"));
        result.put("resolved", resolved);
        result.put("closed", closed);
        result.put("slaWarn", num(raw, "slaWarn"));
        result.put("slaBreach", breach);
        result.put("avgResolveMinutes", raw.get(normalizeKey(raw, "avgResolveMinutes")));
        result.put("avgSatisfaction", raw.get(normalizeKey(raw, "avgSatisfaction")));
        result.put("ratedCount", num(raw, "ratedCount"));
        result.put("sourceAi", sourceAi);
        // SLA 达成率 = 已结束工单中未超时的占比；AI 来源占比 = AI 提单数 / 总工单数
        result.put("slaAchieveRate", finished == 0 ? 1.0 : round((double) (finished - Math.min(breach, finished)) / finished));
        result.put("aiRate", total == 0 ? 0.0 : round((double) sourceAi / total));
        return result;
    }

    private List<Map<String, Object>> buildTrend(int days) {
        Map<String, long[]> byDay = new LinkedHashMap<>();
        LocalDate today = LocalDate.now();
        for (int i = days - 1; i >= 0; i--) {
            byDay.put(today.minusDays(i).toString(), new long[]{0, 0});
        }
        for (Map<String, Object> row : ticketMapper.selectTrendCreated(days)) {
            String day = String.valueOf(row.get(normalizeKey(row, "day")));
            if (byDay.containsKey(day)) {
                byDay.get(day)[0] = num(row, "created");
            }
        }
        for (Map<String, Object> row : ticketMapper.selectTrendResolved(days)) {
            String day = String.valueOf(row.get(normalizeKey(row, "day")));
            if (byDay.containsKey(day)) {
                byDay.get(day)[1] = num(row, "resolved");
            }
        }
        List<Map<String, Object>> list = new ArrayList<>();
        byDay.forEach((day, counts) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("day", day);
            item.put("created", counts[0]);
            item.put("resolved", counts[1]);
            list.add(item);
        });
        return list;
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, java.util.function.Supplier<T> loader) {
        long now = System.currentTimeMillis();
        CacheEntry entry = cache.get(key);
        if (entry != null && now - entry.loadedAt < TTL_MILLIS) {
            return (T) entry.value;
        }
        T value = loader.get();
        cache.put(key, new CacheEntry(value, now));
        return value;
    }

    /** JDBC 驱动/数据库对列别名大小写处理不一致，统一按忽略大小写取值 */
    private String normalizeKey(Map<String, Object> row, String key) {
        for (String k : row.keySet()) {
            if (k.equalsIgnoreCase(key)) {
                return k;
            }
        }
        return key;
    }

    private Object get(Map<String, Object> row, String key) {
        return row.get(normalizeKey(row, key));
    }

    private long num(Map<String, Object> row, String key) {
        Object v = get(row, key);
        return v instanceof Number n ? n.longValue() : 0L;
    }

    private String str(Map<String, Object> row, String key) {
        Object v = get(row, key);
        return v == null ? null : String.valueOf(v);
    }

    private double round(double value) {
        return Math.round(value * 10000) / 10000.0;
    }

    private record CacheEntry(Object value, long loadedAt) {
    }
}
