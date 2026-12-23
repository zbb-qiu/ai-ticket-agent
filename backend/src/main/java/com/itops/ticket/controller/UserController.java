package com.itops.ticket.controller;

import com.itops.ticket.common.Result;
import com.itops.ticket.dto.UserVO;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.AdminUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户下拉列表：
 * - /api/users：管理员/主管（user:manage 或主管）查看全部用户；
 * - /api/users/options：任意登录用户按角色/处理组筛选启用用户（派单、转派、@提及下拉用）。
 */
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final AdminUserService adminUserService;

    @GetMapping
    public Result<List<UserVO>> list(@RequestParam(required = false) Integer role,
                                     @RequestParam(required = false) Long deptId) {
        LoginUser operator = SecurityUtils.getLoginUser();
        if (!operator.isManager() && !operator.hasPerm("user:manage")) {
            throw new com.itops.ticket.common.BusinessException(
                    com.itops.ticket.common.ResultCode.FORBIDDEN, "仅管理员或主管可查看用户列表");
        }
        return Result.ok(adminUserService.options(role, deptId));
    }

    @GetMapping("/options")
    public Result<List<UserVO>> options(@RequestParam(required = false) Integer role,
                                        @RequestParam(required = false) Long deptId) {
        return Result.ok(adminUserService.options(role, deptId));
    }
}
