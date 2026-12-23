package com.itops.ticket.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.Result;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.DepartmentRequest;
import com.itops.ticket.entity.Department;
import com.itops.ticket.entity.User;
import com.itops.ticket.mapper.DepartmentMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.service.AuditService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/** 处理组管理：列表所有登录用户可读（建单/筛选下拉），维护需要 user:manage */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class DepartmentController {

    private final DepartmentMapper departmentMapper;
    private final UserMapper userMapper;
    private final AuditService auditService;

    @GetMapping("/departments")
    public Result<List<Department>> list() {
        return Result.ok(departmentMapper.selectList(new LambdaQueryWrapper<Department>()
                .orderByAsc(Department::getId)));
    }

    @PostMapping("/admin/departments")
    @PreAuthorize("hasAuthority('user:manage')")
    public Result<Department> create(@Valid @RequestBody DepartmentRequest request) {
        Long count = departmentMapper.selectCount(new LambdaQueryWrapper<Department>()
                .eq(Department::getName, request.getName().trim()));
        if (count != null && count > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "处理组名称已存在");
        }
        Department dept = new Department();
        dept.setName(request.getName().trim());
        dept.setDescription(request.getDescription());
        dept.setLeaderId(request.getLeaderId());
        dept.setEnabled(request.getEnabled() == null ? 1 : request.getEnabled());
        dept.setCreateTime(LocalDateTime.now());
        dept.setUpdateTime(LocalDateTime.now());
        departmentMapper.insert(dept);
        auditService.record("DEPT_CREATE", "DEPARTMENT", String.valueOf(dept.getId()), "创建处理组 " + dept.getName());
        return Result.ok(dept);
    }

    @PutMapping("/admin/departments/{id}")
    @PreAuthorize("hasAuthority('user:manage')")
    public Result<Department> update(@PathVariable Long id, @Valid @RequestBody DepartmentRequest request) {
        Department dept = departmentMapper.selectById(id);
        if (dept == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "处理组不存在");
        }
        dept.setName(request.getName().trim());
        dept.setDescription(request.getDescription());
        dept.setLeaderId(request.getLeaderId());
        dept.setEnabled(request.getEnabled() == null ? dept.getEnabled() : request.getEnabled());
        dept.setUpdateTime(LocalDateTime.now());
        departmentMapper.updateById(dept);
        auditService.record("DEPT_UPDATE", "DEPARTMENT", String.valueOf(id), "更新处理组 " + dept.getName());
        return Result.ok(dept);
    }

    @DeleteMapping("/admin/departments/{id}")
    @PreAuthorize("hasAuthority('user:manage')")
    public Result<Void> disable(@PathVariable Long id) {
        Department dept = departmentMapper.selectById(id);
        if (dept == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "处理组不存在");
        }
        Long members = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getDeptId, id));
        if (members != null && members > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "处理组下仍有 " + members + " 名成员，请先调整成员归属");
        }
        dept.setEnabled(0);
        dept.setUpdateTime(LocalDateTime.now());
        departmentMapper.updateById(dept);
        auditService.record("DEPT_DISABLE", "DEPARTMENT", String.valueOf(id), "停用处理组 " + dept.getName());
        return Result.ok(null);
    }
}
