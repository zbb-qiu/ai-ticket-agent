package com.itops.ticket.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.Result;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.SlaPolicyRequest;
import com.itops.ticket.entity.TicketSlaPolicy;
import com.itops.ticket.mapper.TicketSlaPolicyMapper;
import com.itops.ticket.service.AuditService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/admin/sla-policies")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('sla:manage')")
public class SlaPolicyController {

    private final TicketSlaPolicyMapper policyMapper;
    private final AuditService auditService;

    @GetMapping
    public Result<List<TicketSlaPolicy>> list() {
        return Result.ok(policyMapper.selectList(new LambdaQueryWrapper<TicketSlaPolicy>()
                .orderByAsc(TicketSlaPolicy::getPriority)));
    }

    @PostMapping
    public Result<TicketSlaPolicy> create(@Valid @RequestBody SlaPolicyRequest request) {
        TicketSlaPolicy policy = new TicketSlaPolicy();
        policy.setName(request.getName().trim());
        policy.setPriority(request.getPriority());
        policy.setResponseMinutes(request.getResponseMinutes());
        policy.setResolveMinutes(request.getResolveMinutes());
        policy.setEnabled(request.getEnabled() == null ? 1 : request.getEnabled());
        policy.setCreateTime(LocalDateTime.now());
        policy.setUpdateTime(LocalDateTime.now());
        policyMapper.insert(policy);
        auditService.record("SLA_CREATE", "SLA_POLICY", String.valueOf(policy.getId()), "创建 SLA 策略 " + policy.getName());
        return Result.ok(policy);
    }

    @PutMapping("/{id}")
    public Result<TicketSlaPolicy> update(@PathVariable Long id, @Valid @RequestBody SlaPolicyRequest request) {
        TicketSlaPolicy policy = policyMapper.selectById(id);
        if (policy == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "SLA 策略不存在");
        }
        policy.setName(request.getName().trim());
        policy.setPriority(request.getPriority());
        policy.setResponseMinutes(request.getResponseMinutes());
        policy.setResolveMinutes(request.getResolveMinutes());
        policy.setEnabled(request.getEnabled() == null ? policy.getEnabled() : request.getEnabled());
        policy.setUpdateTime(LocalDateTime.now());
        policyMapper.updateById(policy);
        auditService.record("SLA_UPDATE", "SLA_POLICY", String.valueOf(id), "更新 SLA 策略 " + policy.getName());
        return Result.ok(policy);
    }
}
