package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.UserAdminRequest;
import com.itops.ticket.dto.UserVO;
import com.itops.ticket.entity.Department;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.Role;
import com.itops.ticket.mapper.DepartmentMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.security.PermVersionService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 管理员用户管理：增删改查、启停、重置密码、调整角色与处理组 */
@Service
@RequiredArgsConstructor
public class AdminUserService {

    private final UserMapper userMapper;
    private final DepartmentMapper departmentMapper;
    private final PasswordEncoder passwordEncoder;
    private final PermService permService;
    private final AuditService auditService;
    private final PermVersionService permVersionService;

    public PageResult<UserVO> page(Integer role, Long deptId, String keyword, long page, long size) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<User>()
                .eq(role != null, User::getRole, role)
                .eq(deptId != null, User::getDeptId, deptId)
                .and(StringUtils.hasText(keyword), q -> q.likeRight(User::getUsername, keyword.trim())
                        .or().like(User::getNickname, keyword.trim()))
                .orderByAsc(User::getId);
        Page<User> result = userMapper.selectPage(new Page<>(page, Math.min(size, 100)), wrapper);
        Map<Long, String> deptNames = departmentMapper.selectList(null).stream()
                .collect(Collectors.toMap(Department::getId, Department::getName));
        List<UserVO> list = result.getRecords().stream().map(u -> toVO(u, deptNames)).toList();
        return new PageResult<>(list, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /** 下拉选择用：全部启用用户（工程师/主管/员工），任何登录用户可读的仅 id/用户名/角色/组 */
    public List<UserVO> options(Integer role, Long deptId) {
        List<User> users = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getEnabled, 1)
                .eq(role != null, User::getRole, role)
                .eq(deptId != null, User::getDeptId, deptId)
                .orderByAsc(User::getId));
        Map<Long, String> deptNames = departmentMapper.selectList(null).stream()
                .collect(Collectors.toMap(Department::getId, Department::getName));
        return users.stream().map(u -> toVO(u, deptNames)).toList();
    }

    @Transactional
    public UserVO create(UserAdminRequest request) {
        String username = request.getUsername().trim();
        Long count = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getUsername, username));
        if (count != null && count > 0) {
            throw new BusinessException(ResultCode.USERNAME_EXISTS);
        }
        if (!StringUtils.hasText(request.getPassword())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "新建用户必须设置密码");
        }
        if (!Role.isValid(request.getRole())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "角色取值 0~3");
        }
        if (request.getDeptId() != null) {
            requireDept(request.getDeptId());
        }
        User user = new User();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setNickname(StringUtils.hasText(request.getNickname()) ? request.getNickname().trim() : null);
        user.setRole(request.getRole());
        user.setDeptId(request.getDeptId());
        user.setEnabled(request.getEnabled() == null ? 1 : request.getEnabled());
        user.setCreateTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.USERNAME_EXISTS);
        }
        auditService.record("USER_CREATE", "USER", String.valueOf(user.getId()), "创建用户 " + username + "，角色 " + Role.nameOf(request.getRole()));
        return toVO(user, deptNames());
    }

    @Transactional
    public UserVO update(Long id, UserAdminRequest request, LoginUser operator) {
        User existing = userMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        boolean self = existing.getId().equals(operator.getId());
        // 防止管理员误把自己降级/停用后系统无人可管理
        if (self && (request.getRole() != null && !request.getRole().equals(existing.getRole())
                || request.getEnabled() != null && request.getEnabled() == 0)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不能修改自己的角色或停用自己");
        }
        if (request.getDeptId() != null) {
            requireDept(request.getDeptId());
        }
        if (StringUtils.hasText(request.getNickname())) {
            existing.setNickname(request.getNickname().trim());
        }
        if (request.getRole() != null) {
            if (!Role.isValid(request.getRole())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "角色取值 0~3");
            }
            existing.setRole(request.getRole());
        }
        existing.setDeptId(request.getDeptId());
        if (request.getEnabled() != null) {
            existing.setEnabled(request.getEnabled());
        }
        if (StringUtils.hasText(request.getPassword())) {
            existing.setPassword(passwordEncoder.encode(request.getPassword()));
        }
        existing.setUpdateTime(LocalDateTime.now());
        userMapper.updateById(existing);
        // 角色/处理组/启停/密码变更均递增权限版本，旧 token 自动刷新或失效
        permVersionService.bumpVersion();
        auditService.record("USER_UPDATE", "USER", String.valueOf(id),
                "更新用户 " + existing.getUsername() + "，角色 " + Role.nameOf(existing.getRole())
                        + (request.getPassword() != null && !request.getPassword().isBlank() ? "（重置密码）" : ""));
        return toVO(existing, deptNames());
    }

    /** 软停用：保留工单关联，停用后无法登录 */
    @Transactional
    public void disable(Long id, LoginUser operator) {
        User existing = userMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        if (existing.getId().equals(operator.getId())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不能停用自己");
        }
        userMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getId, id)
                .set(User::getEnabled, 0)
                .set(User::getUpdateTime, LocalDateTime.now()));
        permVersionService.bumpVersion();
        auditService.record("USER_DISABLE", "USER", String.valueOf(id), "停用用户 " + existing.getUsername());
    }

    private Department requireDept(Long deptId) {
        Department dept = departmentMapper.selectById(deptId);
        if (dept == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "处理组不存在");
        }
        return dept;
    }

    private Map<Long, String> deptNames() {
        return departmentMapper.selectList(null).stream()
                .collect(Collectors.toMap(Department::getId, Department::getName));
    }

    private UserVO toVO(User user, Map<Long, String> deptNames) {
        UserVO vo = new UserVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setRole(user.getRole());
        vo.setRoleName(Role.nameOf(user.getRole()));
        vo.setDeptId(user.getDeptId());
        vo.setDeptName(user.getDeptId() == null ? null : deptNames.get(user.getDeptId()));
        vo.setEnabled(user.getEnabled());
        vo.setPerms(permService.permsOfRole(user.getRole()));
        return vo;
    }
}
