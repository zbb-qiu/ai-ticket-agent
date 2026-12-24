package com.itops.ticket.controller;

import com.itops.ticket.change.ChangeService;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.ChangeDtos;
import com.itops.ticket.entity.ChangeRequest;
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

/** 变更管理接口（v3.0-C）：草稿 → 提交审批 → 批准 → 实施 → 完成 */
@RestController
@RequestMapping("/api/changes")
@RequiredArgsConstructor
public class ChangeController {

    private final ChangeService changeService;

    @GetMapping
    @PreAuthorize("hasAuthority('change:view')")
    public Result<PageResult<ChangeRequest>> page(@RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) Integer status,
                                                  @RequestParam(required = false) Integer type,
                                                  @RequestParam(defaultValue = "1") long page,
                                                  @RequestParam(defaultValue = "10") long size) {
        return Result.ok(changeService.page(keyword, status, type, page, size, SecurityUtils.getLoginUser()));
    }

    @GetMapping("/calendar")
    @PreAuthorize("hasAuthority('change:view')")
    public Result<java.util.List<Map<String, Object>>> calendar(@RequestParam(required = false) String start,
                                                                @RequestParam(required = false) String end) {
        return Result.ok(changeService.calendar(start, end, SecurityUtils.getLoginUser()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('change:create')")
    public Result<ChangeRequest> create(@RequestBody ChangeDtos.CreateRequest request) {
        return Result.ok(changeService.create(request, SecurityUtils.getLoginUser()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('change:view')")
    public Result<Map<String, Object>> detail(@PathVariable Long id) {
        return Result.ok(changeService.detail(id, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('change:create') or hasAuthority('change:manage')")
    public Result<ChangeRequest> update(@PathVariable Long id, @RequestBody ChangeDtos.UpdateRequest request) {
        return Result.ok(changeService.update(id, request, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/submit")
    @PreAuthorize("hasAuthority('change:create')")
    public Result<ChangeRequest> submit(@PathVariable Long id, @RequestBody ChangeDtos.SubmitRequest request) {
        return Result.ok(changeService.submit(id, request == null ? null : request.templateId(), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/start")
    @PreAuthorize("hasAuthority('change:handle') or hasAuthority('change:manage')")
    public Result<ChangeRequest> start(@PathVariable Long id) {
        return Result.ok(changeService.startImplement(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("hasAuthority('change:handle') or hasAuthority('change:manage')")
    public Result<ChangeRequest> complete(@PathVariable Long id, @RequestBody(required = false) ChangeDtos.CompleteRequest request) {
        return Result.ok(changeService.complete(id, request == null ? null : request.resultRemark(), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('change:create') or hasAuthority('change:manage')")
    public Result<ChangeRequest> cancel(@PathVariable Long id, @RequestBody(required = false) ChangeDtos.RemarkRequest request) {
        return Result.ok(changeService.cancel(id, request == null ? null : request.remark(), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/cis")
    @PreAuthorize("hasAuthority('change:create') or hasAuthority('change:manage')")
    public Result<ChangeRequest> replaceCis(@PathVariable Long id, @RequestBody ChangeDtos.CiRequest request) {
        ChangeRequest change = changeService.require(id);
        changeService.replaceCis(id, request == null ? null : request.ciIds());
        return Result.ok(change);
    }

    @DeleteMapping("/{id}/cis/{ciId}")
    @PreAuthorize("hasAuthority('change:create') or hasAuthority('change:manage')")
    public Result<Void> removeCi(@PathVariable Long id, @PathVariable Long ciId) {
        changeService.removeCi(id, ciId, SecurityUtils.getLoginUser());
        return Result.ok(null);
    }
}
