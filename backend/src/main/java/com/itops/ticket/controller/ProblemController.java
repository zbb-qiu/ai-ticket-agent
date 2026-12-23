package com.itops.ticket.controller;

import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.ProblemDtos;
import com.itops.ticket.entity.KbDocument;
import com.itops.ticket.entity.Problem;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.ProblemService;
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

/** 问题管理接口（v3.0-B）：ITIL Problem，关联重复事件工单并沉淀根因 */
@RestController
@RequestMapping("/api/problems")
@RequiredArgsConstructor
public class ProblemController {

    private final ProblemService problemService;

    @GetMapping
    @PreAuthorize("hasAuthority('problem:view')")
    public Result<PageResult<Problem>> page(@RequestParam(required = false) String keyword,
                                            @RequestParam(required = false) Integer status,
                                            @RequestParam(required = false) Integer priority,
                                            @RequestParam(defaultValue = "1") long page,
                                            @RequestParam(defaultValue = "10") long size) {
        return Result.ok(problemService.page(keyword, status, priority, page, size, SecurityUtils.getLoginUser()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('problem:create')")
    public Result<Problem> create(@RequestBody ProblemDtos.CreateRequest request) {
        return Result.ok(problemService.create(request, SecurityUtils.getLoginUser()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('problem:view')")
    public Result<Map<String, Object>> detail(@PathVariable Long id) {
        return Result.ok(problemService.detail(id, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('problem:handle') or hasAuthority('problem:manage')")
    public Result<Problem> update(@PathVariable Long id, @RequestBody ProblemDtos.UpdateRequest request) {
        return Result.ok(problemService.update(id, request, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/claim")
    @PreAuthorize("hasAuthority('problem:handle') or hasAuthority('problem:manage')")
    public Result<Problem> claim(@PathVariable Long id) {
        return Result.ok(problemService.claim(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("hasAuthority('problem:handle') or hasAuthority('problem:manage')")
    public Result<Problem> resolve(@PathVariable Long id, @RequestBody ProblemDtos.ResolveRequest request) {
        return Result.ok(problemService.resolve(id, request, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAuthority('problem:handle') or hasAuthority('problem:manage')")
    public Result<Problem> close(@PathVariable Long id, @RequestBody(required = false) ProblemDtos.RemarkRequest request) {
        return Result.ok(problemService.close(id, request, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/reopen")
    @PreAuthorize("hasAuthority('problem:handle') or hasAuthority('problem:manage')")
    public Result<Problem> reopen(@PathVariable Long id) {
        return Result.ok(problemService.reopen(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('problem:manage')")
    public Result<Problem> cancel(@PathVariable Long id, @RequestBody(required = false) ProblemDtos.RemarkRequest request) {
        return Result.ok(problemService.cancel(id, request, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/tickets")
    @PreAuthorize("hasAuthority('problem:handle') or hasAuthority('problem:manage')")
    public Result<Map<String, Object>> linkTickets(@PathVariable Long id, @RequestBody ProblemDtos.LinkRequest request) {
        int added = problemService.linkTickets(id, request, SecurityUtils.getLoginUser());
        return Result.ok(Map.of("added", added));
    }

    @DeleteMapping("/{id}/tickets/{ticketId}")
    @PreAuthorize("hasAuthority('problem:handle') or hasAuthority('problem:manage')")
    public Result<Void> unlinkTicket(@PathVariable Long id, @PathVariable Long ticketId) {
        problemService.unlinkTicket(id, ticketId, SecurityUtils.getLoginUser());
        return Result.ok(null);
    }

    @PostMapping("/{id}/to-kb")
    @PreAuthorize("hasAuthority('problem:handle') or hasAuthority('problem:manage')")
    public Result<KbDocument> toKb(@PathVariable Long id) {
        return Result.ok(problemService.toKb(id, SecurityUtils.getLoginUser()));
    }
}
