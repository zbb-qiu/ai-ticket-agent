package com.itops.ticket.controller;

import com.itops.ticket.common.Result;
import com.itops.ticket.dto.ChangePasswordRequest;
import com.itops.ticket.dto.LoginRequest;
import com.itops.ticket.dto.LoginResponse;
import com.itops.ticket.dto.RegisterRequest;
import com.itops.ticket.dto.UserVO;
import com.itops.ticket.ratelimit.RateLimit;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register")
    @RateLimit(key = "auth:register", limit = 10, windowSeconds = 3600)
    public Result<UserVO> register(@Valid @RequestBody RegisterRequest request) {
        return Result.ok(authService.register(request));
    }

    @PostMapping("/login")
    @RateLimit(key = "auth:login", limit = 30, windowSeconds = 60)
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return Result.ok(authService.login(request));
    }

    @GetMapping("/me")
    public Result<UserVO> me() {
        return Result.ok(authService.getById(SecurityUtils.getLoginUser().getId()));
    }

    /** 个人中心自助修改密码（需登录） */
    @PostMapping("/password")
    @RateLimit(key = "auth:password", limit = 10, windowSeconds = 60)
    public Result<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(SecurityUtils.getLoginUser().getId(), request);
        return Result.ok();
    }
}
