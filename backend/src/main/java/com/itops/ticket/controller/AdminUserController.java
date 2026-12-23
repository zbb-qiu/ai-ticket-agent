package com.itops.ticket.controller;

import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.UserAdminRequest;
import com.itops.ticket.dto.UserVO;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.AdminUserService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/users")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('user:manage')")
public class AdminUserController {

    private final AdminUserService adminUserService;

    @GetMapping
    public Result<PageResult<UserVO>> page(@RequestParam(required = false) Integer role,
                                           @RequestParam(required = false) Long deptId,
                                           @RequestParam(required = false) String keyword,
                                           @RequestParam(defaultValue = "1") long page,
                                           @RequestParam(defaultValue = "10") long size) {
        return Result.ok(adminUserService.page(role, deptId, keyword, page, size));
    }

    @PostMapping
    public Result<UserVO> create(@Valid @RequestBody UserAdminRequest request) {
        return Result.ok(adminUserService.create(request));
    }

    @PutMapping("/{id}")
    public Result<UserVO> update(@PathVariable Long id, @Valid @RequestBody UserAdminRequest request) {
        return Result.ok(adminUserService.update(id, request, SecurityUtils.getLoginUser()));
    }

    @DeleteMapping("/{id}")
    public Result<Void> disable(@PathVariable Long id) {
        adminUserService.disable(id, SecurityUtils.getLoginUser());
        return Result.ok(null);
    }
}
