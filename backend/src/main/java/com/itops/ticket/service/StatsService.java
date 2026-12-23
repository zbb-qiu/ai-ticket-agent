package com.itops.ticket.service;

import com.itops.ticket.enums.TicketPriority;
import com.itops.ticket.mapper.TicketMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 统计看板：SQL 聚合 + 进程内 60s 短缓存（单实例部署足够；多实例可换 Redis）。
 * 工单写操作后调用 evict() 主动失效，保证看板数字及时。
 */
@Service
@RequiredArgsConstructor
public class StatsService {

    private static final long TTL_MILLIS = 60_000L;

    private final TicketMapper ticketMapper;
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
