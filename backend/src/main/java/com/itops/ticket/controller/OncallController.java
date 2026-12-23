package com.itops.ticket.controller;

import com.itops.ticket.common.Result;
import com.itops.ticket.dto.OncallDtos;
import com.itops.ticket.oncall.OncallService;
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

import java.util.List;
import java.util.Map;

/** 值班排班与技能接口（v3.1-H） */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class OncallController {

    private final OncallService oncallService;

    @GetMapping("/oncall")
    @PreAuthorize("hasAuthority('oncall:view')")
    public Result<List<Map<String, Object>>> list(@RequestParam(required = false) Long deptId,
                                                  @RequestParam(required = false) String from,
                                                  @RequestParam(required = false) String to) {
        return Result.ok(oncallService.list(deptId, from, to));
    }

    @GetMapping("/oncall/today")
    @PreAuthorize("hasAuthority('oncall:view')")
    public Result<List<Map<String, Object>>> today(@RequestParam(required = false) Long deptId) {
        return Result.ok(oncallService.today(deptId));
    }

    @PostMapping("/oncall")
    @PreAuthorize("hasAuthority('oncall:manage')")
    public Result<Map<String, Object>> create(@RequestBody OncallDtos.ScheduleRequest request) {
        return Result.ok(oncallService.save(null, request, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/oncall/{id}")
    @PreAuthorize("hasAuthority('oncall:manage')")
    public Result<Map<String, Object>> update(@PathVariable Long id, @RequestBody OncallDtos.ScheduleRequest request) {
        return Result.ok(oncallService.save(id, request, SecurityUtils.getLoginUser()));
    }

    @DeleteMapping("/oncall/{id}")
    @PreAuthorize("hasAuthority('oncall:manage')")
    public Result<Void> delete(@PathVariable Long id) {
        oncallService.delete(id, SecurityUtils.getLoginUser());
        return Result.ok(null);
    }

    @GetMapping("/skills")
    @PreAuthorize("hasAuthority('oncall:view')")
    public Result<List<Map<String, Object>>> skills(@RequestParam(required = false) Long deptId) {
        return Result.ok(oncallService.listSkills(deptId));
    }

    @PutMapping("/skills/{userId}")
    @PreAuthorize("hasAuthority('skill:manage')")
    public Result<List<Map<String, Object>>> saveSkills(@PathVariable Long userId,
                                                        @RequestBody OncallDtos.SkillsRequest request) {
        return Result.ok(oncallService.saveSkills(userId, request, SecurityUtils.getLoginUser()));
    }
}
