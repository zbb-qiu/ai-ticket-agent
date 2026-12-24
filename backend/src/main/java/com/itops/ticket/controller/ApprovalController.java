package com.itops.ticket.controller;

import com.itops.ticket.approval.ApprovalService;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.ApprovalDtos;
import com.itops.ticket.entity.ApprovalInstance;
import com.itops.ticket.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 审批中心与审批模板接口（v3.0-C） */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ApprovalController {

    private final ApprovalService approvalService;

    // ---------- 模板 ----------

    @GetMapping("/approval/templates")
    @PreAuthorize("hasAuthority('approval:manage') or hasAuthority('change:create')")
    public Result<List<Map<String, Object>>> templates(@RequestParam(required = false) String bizType) {
        return Result.ok(approvalService.listTemplates(bizType));
    }

    @GetMapping("/approval/templates/{id}")
    @PreAuthorize("hasAuthority('approval:manage') or hasAuthority('change:create')")
    public Result<Map<String, Object>> templateDetail(@PathVariable Long id) {
        return Result.ok(approvalService.templateDetail(id));
    }

    @PostMapping("/approval/templates")
    @PreAuthorize("hasAuthority('approval:manage')")
    public Result<Map<String, Object>> createTemplate(@RequestBody ApprovalDtos.TemplateRequest request) {
        return Result.ok(approvalService.saveTemplate(null, request, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/approval/templates/{id}")
    @PreAuthorize("hasAuthority('approval:manage')")
    public Result<Map<String, Object>> updateTemplate(@PathVariable Long id, @RequestBody ApprovalDtos.TemplateRequest request) {
        return Result.ok(approvalService.saveTemplate(id, request, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/approval/templates/{id}/status")
    @PreAuthorize("hasAuthority('approval:manage')")
    public Result<Void> setTemplateStatus(@PathVariable Long id, @RequestBody ApprovalDtos.StatusRequest request) {
        approvalService.setTemplateStatus(id, request != null && Boolean.TRUE.equals(request.enabled()));
        return Result.ok(null);
    }

    // ---------- 审批实例 ----------

    @GetMapping("/approvals/todo")
    @PreAuthorize("hasAuthority('approval:view')")
    public Result<PageResult<Map<String, Object>>> todo(@RequestParam(defaultValue = "1") long page,
                                                        @RequestParam(defaultValue = "10") long size) {
        return Result.ok(approvalService.todo(SecurityUtils.getLoginUser(), page, size));
    }

    @GetMapping("/approvals/mine")
    @PreAuthorize("hasAuthority('approval:view')")
    public Result<PageResult<ApprovalInstance>> mine(@RequestParam(defaultValue = "1") long page,
                                                     @RequestParam(defaultValue = "10") long size) {
        return Result.ok(approvalService.mine(SecurityUtils.getLoginUser(), page, size));
    }

    @GetMapping("/approvals/{id}")
    @PreAuthorize("hasAuthority('approval:view')")
    public Result<Map<String, Object>> detail(@PathVariable Long id) {
        return Result.ok(approvalService.detail(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/approvals/{id}/approve")
    @PreAuthorize("hasAuthority('approval:view')")
    public Result<ApprovalInstance> approve(@PathVariable Long id, @RequestBody(required = false) ApprovalDtos.ActionRequest request) {
        return Result.ok(approvalService.approve(id, request == null ? null : request.comment(), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/approvals/{id}/reject")
    @PreAuthorize("hasAuthority('approval:view')")
    public Result<ApprovalInstance> reject(@PathVariable Long id, @RequestBody(required = false) ApprovalDtos.ActionRequest request) {
        return Result.ok(approvalService.reject(id, request == null ? null : request.comment(), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/approvals/{id}/withdraw")
    @PreAuthorize("hasAuthority('approval:view')")
    public Result<ApprovalInstance> withdraw(@PathVariable Long id) {
        return Result.ok(approvalService.withdraw(id, SecurityUtils.getLoginUser()));
    }

    /** 手动补偿触发审批超时扫描（与定时任务同一逻辑，便于运维与验收） */
    @PostMapping("/approvals/scan-timeout")
    @PreAuthorize("hasAuthority('approval:manage')")
    public Result<Map<String, Object>> scanTimeout() {
        return Result.ok(approvalService.scanTimeoutTasks());
    }
}
