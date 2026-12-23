package com.itops.ticket.controller;

import com.itops.ticket.automation.AutomationService;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.AutomationDtos;
import com.itops.ticket.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 自动化规则引擎接口（v3.1-G） */
@RestController
@RequestMapping("/api/automations")
@RequiredArgsConstructor
public class AutomationController {

    private final AutomationService automationService;

    @GetMapping
    @PreAuthorize("hasAuthority('automation:view')")
    public Result<PageResult<Map<String, Object>>> page(@RequestParam(required = false) String keyword,
                                                        @RequestParam(required = false) Integer enabled,
                                                        @RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "10") int size) {
        return Result.ok(automationService.page(keyword, enabled, page, size));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('automation:manage')")
    public Result<Map<String, Object>> create(@RequestBody AutomationDtos.RuleRequest request) {
        return Result.ok(automationService.save(null, request, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('automation:manage')")
    public Result<Map<String, Object>> update(@PathVariable Long id, @RequestBody AutomationDtos.RuleRequest request) {
        return Result.ok(automationService.save(id, request, SecurityUtils.getLoginUser()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('automation:manage')")
    public Result<Void> delete(@PathVariable Long id) {
        automationService.delete(id, SecurityUtils.getLoginUser());
        return Result.ok(null);
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAuthority('automation:manage')")
    public Result<Void> setStatus(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        automationService.setStatus(id, body != null && Boolean.TRUE.equals(body.get("enabled")));
        return Result.ok(null);
    }

    @PostMapping("/test")
    @PreAuthorize("hasAuthority('automation:manage')")
    public Result<Map<String, Object>> test(@RequestBody AutomationDtos.TestRequest request) {
        return Result.ok(automationService.test(request));
    }

    @GetMapping("/logs")
    @PreAuthorize("hasAuthority('automation:view')")
    public Result<PageResult<Map<String, Object>>> logs(@RequestParam(required = false) Long ticketId,
                                                        @RequestParam(required = false) Long ruleId,
                                                        @RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "10") int size) {
        return Result.ok(automationService.logs(ticketId, ruleId, page, size));
    }
}
