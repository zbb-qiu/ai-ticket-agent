package com.itops.ticket.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.entity.AuditLog;
import com.itops.ticket.mapper.AuditLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/audit-logs")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('audit:view')")
public class AuditLogController {

    private final AuditLogMapper auditLogMapper;

    @GetMapping
    public Result<PageResult<AuditLog>> page(@RequestParam(required = false) String action,
                                             @RequestParam(required = false) String operator,
                                             @RequestParam(defaultValue = "1") long page,
                                             @RequestParam(defaultValue = "10") long size) {
        LambdaQueryWrapper<AuditLog> wrapper = new LambdaQueryWrapper<AuditLog>()
                .like(StringUtils.hasText(action), AuditLog::getAction, action == null ? null : action.trim())
                .like(StringUtils.hasText(operator), AuditLog::getOperatorName, operator == null ? null : operator.trim())
                .orderByDesc(AuditLog::getCreateTime)
                .orderByDesc(AuditLog::getId);
        Page<AuditLog> result = auditLogMapper.selectPage(new Page<>(page, Math.min(size, 100)), wrapper);
        return Result.ok(new PageResult<>(result.getRecords(), result.getTotal(), result.getCurrent(),
                result.getSize(), result.getPages()));
    }
}
