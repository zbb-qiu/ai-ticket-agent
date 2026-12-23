package com.itops.ticket.service;

import com.itops.ticket.enums.Role;
import com.itops.ticket.mapper.SysRolePermissionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 角色权限点读取与维护（权限点随 JWT 下发，接口层不查库） */
@Service
@RequiredArgsConstructor
public class PermService {

    private final SysRolePermissionMapper rolePermissionMapper;

    public Set<String> permsOfRole(Integer role) {
        return permsOfRoleCode(Role.codeOf(role));
    }

    public Set<String> permsOfRoleCode(String roleCode) {
        if (roleCode == null) {
            return Set.of();
        }
        return new HashSet<>(rolePermissionMapper.selectPermsByRole(roleCode));
    }

    /** 全量覆盖某角色的权限点：先删后插，在一个事务内完成 */
    @Transactional
    public void updateRolePerms(String roleCode, List<String> perms) {
        rolePermissionMapper.deleteByRole(roleCode);
        for (String perm : perms) {
            rolePermissionMapper.insertOne(roleCode, perm);
        }
    }
}
