package com.itops.ticket.controller;

import com.itops.ticket.catalog.ServiceCatalogService;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.CatalogDtos;
import com.itops.ticket.security.SecurityUtils;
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

import java.util.List;
import java.util.Map;

/** 服务目录接口（v3.0-E）：员工浏览 + 管理端维护 */
@RestController
@RequestMapping("/api/catalog")
@RequiredArgsConstructor
public class CatalogController {

    private final ServiceCatalogService catalogService;

    @GetMapping
    @PreAuthorize("hasAuthority('catalog:view')")
    public Result<List<Map<String, Object>>> list(@RequestParam(required = false) String category) {
        return Result.ok(catalogService.listEnabled(category));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('catalog:view')")
    public Result<Map<String, Object>> detail(@PathVariable Long id) {
        return Result.ok(catalogService.detail(id));
    }

    @GetMapping("/manage/list")
    @PreAuthorize("hasAuthority('catalog:manage')")
    public Result<List<Map<String, Object>>> listAll() {
        return Result.ok(catalogService.listAll());
    }

    @PostMapping("/manage")
    @PreAuthorize("hasAuthority('catalog:manage')")
    public Result<Map<String, Object>> create(@RequestBody CatalogDtos.SaveRequest request) {
        return Result.ok(catalogService.save(null, request, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/manage/{id}")
    @PreAuthorize("hasAuthority('catalog:manage')")
    public Result<Map<String, Object>> update(@PathVariable Long id, @RequestBody CatalogDtos.SaveRequest request) {
        return Result.ok(catalogService.save(id, request, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/manage/{id}/status")
    @PreAuthorize("hasAuthority('catalog:manage')")
    public Result<Void> setStatus(@PathVariable Long id, @RequestBody CatalogDtos.StatusRequest request) {
        catalogService.setStatus(id, request != null && Boolean.TRUE.equals(request.enabled()));
        return Result.ok(null);
    }

    @DeleteMapping("/manage/{id}")
    @PreAuthorize("hasAuthority('catalog:manage')")
    public Result<Void> remove(@PathVariable Long id) {
        catalogService.remove(id, SecurityUtils.getLoginUser());
        return Result.ok(null);
    }
}
