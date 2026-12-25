package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.ChangePasswordRequest;
import com.itops.ticket.dto.LoginRequest;
import com.itops.ticket.dto.LoginResponse;
import com.itops.ticket.dto.RegisterRequest;
import com.itops.ticket.dto.UserVO;
import com.itops.ticket.entity.Department;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.Role;
import com.itops.ticket.mapper.DepartmentMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.PermVersionService;
import com.itops.ticket.security.JwtUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Set;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserMapper userMapper;
    private final DepartmentMapper departmentMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtils jwtUtils;
    private final PermService permService;
    private final PermVersionService permVersionService;

    public UserVO register(RegisterRequest request) {
        String username = request.getUsername().trim();
        Long count = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getUsername, username));
        if (count != null && count > 0) {
            throw new BusinessException(ResultCode.USERNAME_EXISTS);
        }

        User user = new User();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        // 自助注册一律为普通员工（报单人），避免任意用户注册成管理员/工程师提权；角色调整由管理员在后台完成
        user.setRole(Role.EMPLOYEE);
        user.setEnabled(1);
        // 默认归属服务台，便于管理员在后台调整
        Department defaultDept = departmentMapper.selectOne(new LambdaQueryWrapper<Department>()
                .orderByAsc(Department::getId).last("LIMIT 1"));
        if (defaultDept != null) {
            user.setDeptId(defaultDept.getId());
        }
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // 并发注册同名用户时由 uk_username 兜底
            throw new BusinessException(ResultCode.USERNAME_EXISTS);
        }
        return toVO(user);
    }

    public LoginResponse login(LoginRequest request) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, request.getUsername().trim()));
        // 用户不存在与密码错误返回同一提示，避免账号枚举
        if (user == null || !passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new BusinessException(ResultCode.INVALID_CREDENTIALS);
        }
        if (user.getEnabled() != null && user.getEnabled() == 0) {
            throw new BusinessException(ResultCode.FORBIDDEN, "账号已停用，请联系管理员");
        }

        Set<String> perms = permService.permsOfRole(user.getRole());
        LoginResponse response = new LoginResponse();
        response.setToken(jwtUtils.generateToken(user.getId(), user.getUsername(), user.getRole(),
                user.getDeptId(), perms, permVersionService.currentVersion()));
        response.setTokenType("Bearer");
        response.setExpiresIn(jwtUtils.getExpireSeconds());
        response.setUser(toVO(user, perms));
        return response;
    }

    /** 个人中心自助改密：校验原密码，避免只凭已登录 token 就能改掉密码 */
    public void changePassword(Long userId, ChangePasswordRequest request) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "用户不存在或已被删除");
        }
        if (!passwordEncoder.matches(request.getOldPassword(), user.getPassword())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "原密码不正确");
        }
        if (request.getOldPassword().equals(request.getNewPassword())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "新密码不能与原密码相同");
        }
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getPassword, passwordEncoder.encode(request.getNewPassword())));
    }

    public UserVO getById(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "用户不存在或已被删除");
        }
        return toVO(user);
    }

    private UserVO toVO(User user) {
        return toVO(user, permService.permsOfRole(user.getRole()));
    }

    private UserVO toVO(User user, Set<String> perms) {
        UserVO vo = new UserVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setRole(user.getRole());
        vo.setRoleName(Role.nameOf(user.getRole()));
        vo.setDeptId(user.getDeptId());
        if (user.getDeptId() != null) {
            Department dept = departmentMapper.selectById(user.getDeptId());
            vo.setDeptName(dept == null ? null : dept.getName());
        }
        vo.setEnabled(user.getEnabled());
        vo.setPerms(perms);
        return vo;
    }
}
