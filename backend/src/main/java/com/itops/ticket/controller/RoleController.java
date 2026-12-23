package com.itops.ticket.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.Result;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.RolePermRequest;
import com.itops.ticket.entity.SysPermission;
import com.itops.ticket.entity.SysRole;
import com.itops.ticket.mapper.SysPermissionMapper;
import com.itops.ticket.mapper.SysRoleMapper;
import com.itops.ticket.service.AuditService;
import com.itops.ticket.service.PermService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 角色与权限点管理（仅 role:manage）：权限点变更后需用户重新登录刷新 JWT 才生效 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('role:manage')")
public class RoleController {

    private final SysRoleMapper roleMapper;
    private final SysPermissionMapper permissionMapper;
    private final PermService permService;
    private final AuditService auditService;

    @GetMapping("/roles")
    public Result<List<Map<String, Object>>> roles() {
        List<SysRole> roles = roleMapper.selectList(new LambdaQueryWrapper<SysRole>().orderByAsc(SysRole::getSort));
        List<Map<String, Object>> result = roles.stream().map(role -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", role.getCode());
            item.put("name", role.getName());
            item.put("description", role.getDescription());
            item.put("sort", role.getSort());
            item.put("perms", permService.permsOfRoleCode(role.getCode()));
            return item;
        }).toList();
        return Result.ok(result);
    }

    @GetMapping("/permissions")
    public Result<List<SysPermission>> permissions() {
        return Result.ok(permissionMapper.selectList(new LambdaQueryWrapper<SysPermission>()
                .orderByAsc(SysPermission::getModule).orderByAsc(SysPermission::getCode)));
    }

    @PutMapping("/roles/{code}/permissions")
    public Result<Void> updateRolePerms(@PathVariable String code, @Valid @RequestBody RolePermRequest request) {
        SysRole role = roleMapper.selectById(code);
        if (role == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "角色不存在");
        }
        Set<String> validPerms = permissionMapper.selectList(null).stream()
                .map(SysPermission::getCode).collect(java.util.stream.Collectors.toSet());
        List<String> invalid = request.getPerms().stream().filter(p -> !validPerms.contains(p)).toList();
        if (!invalid.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "存在未知权限点：" + invalid);
        }
        permService.updateRolePerms(code, request.getPerms());
        auditService.record("ROLE_PERM_UPDATE", "ROLE", code, "更新角色权限点：" + request.getPerms());
        return Result.ok(null);
    }
}
