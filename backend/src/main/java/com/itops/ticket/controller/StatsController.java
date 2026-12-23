package com.itops.ticket.controller;

import com.itops.ticket.common.Result;
import com.itops.ticket.service.StatsService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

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
}
