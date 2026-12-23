package com.itops.ticket.controller;

import com.itops.ticket.common.Result;
import com.itops.ticket.service.StatsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/stats")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('stats:view')")
public class StatsController {

    private final StatsService statsService;

    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        return Result.ok(statsService.overview());
    }

    @GetMapping("/trend")
    public Result<List<Map<String, Object>>> trend(@RequestParam(defaultValue = "7") int days) {
        return Result.ok(statsService.trend(days));
    }

    @GetMapping("/category-dist")
    public Result<List<Map<String, Object>>> categoryDist() {
        return Result.ok(statsService.categoryDist());
    }

    @GetMapping("/priority-dist")
    public Result<List<Map<String, Object>>> priorityDist() {
        return Result.ok(statsService.priorityDist());
    }

    @GetMapping("/workload")
    public Result<List<Map<String, Object>>> workload() {
        return Result.ok(statsService.workload());
    }

    /** 满意度分析（v3.1-K） */
    @GetMapping("/csat")
    public Result<Map<String, Object>> csat(@RequestParam(required = false) String from,
                                            @RequestParam(required = false) String to,
                                            @RequestParam(defaultValue = "group") String groupBy) {
        return Result.ok(statsService.csat(from, to, groupBy));
    }

    /** 工单 CSV 导出（UTF-8 BOM），单次最多 5000 行 */
    @GetMapping("/export/tickets")
    public ResponseEntity<byte[]> exportTickets(@RequestParam(required = false) Integer status,
                                                @RequestParam(required = false) Integer priority,
                                                @RequestParam(required = false) Long groupId,
                                                @RequestParam(required = false) String from,
                                                @RequestParam(required = false) String to) {
        String csv = statsService.exportTickets(status, priority, groupId, from, to);
        byte[] bytes = csv.getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"tickets.csv\"");
        headers.setContentLength(bytes.length);
        return ResponseEntity.ok().headers(headers).body(bytes);
    }
}
