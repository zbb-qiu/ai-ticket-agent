package com.itops.ticket.controller;

import com.itops.ticket.cmdb.CmdbService;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.CmdbDtos;
import com.itops.ticket.entity.CiItem;
import com.itops.ticket.entity.CiLink;
import com.itops.ticket.entity.CiRelation;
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

/** CMDB 配置项接口（v3.0-D）：台账、关系、影响分析、单据关联 */
@RestController
@RequestMapping("/api/cmdb")
@RequiredArgsConstructor
public class CmdbController {

    private final CmdbService cmdbService;

    @GetMapping
    @PreAuthorize("hasAuthority('cmdb:view')")
    public Result<PageResult<CiItem>> page(@RequestParam(required = false) String keyword,
                                           @RequestParam(required = false) String ciType,
                                           @RequestParam(required = false) Integer env,
                                           @RequestParam(required = false) Integer status,
                                           @RequestParam(defaultValue = "1") long page,
                                           @RequestParam(defaultValue = "10") long size) {
        return Result.ok(cmdbService.page(keyword, ciType, env, status, page, size));
    }

    @GetMapping("/stats")
    @PreAuthorize("hasAuthority('cmdb:view')")
    public Result<Map<String, Object>> stats() {
        return Result.ok(cmdbService.stats());
    }

    @PostMapping
    @PreAuthorize("hasAuthority('cmdb:manage')")
    public Result<CiItem> create(@RequestBody CmdbDtos.SaveRequest request) {
        return Result.ok(cmdbService.create(request, com.itops.ticket.security.SecurityUtils.getLoginUser()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('cmdb:view')")
    public Result<Map<String, Object>> detail(@PathVariable Long id) {
        return Result.ok(cmdbService.detail(id));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('cmdb:manage')")
    public Result<CiItem> update(@PathVariable Long id, @RequestBody CmdbDtos.SaveRequest request) {
        return Result.ok(cmdbService.update(id, request, com.itops.ticket.security.SecurityUtils.getLoginUser()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('cmdb:manage')")
    public Result<Void> delete(@PathVariable Long id) {
        cmdbService.delete(id, com.itops.ticket.security.SecurityUtils.getLoginUser());
        return Result.ok(null);
    }

    @PostMapping("/{id}/relations")
    @PreAuthorize("hasAuthority('cmdb:manage')")
    public Result<CiRelation> addRelation(@PathVariable Long id, @RequestBody CmdbDtos.RelationRequest request) {
        return Result.ok(cmdbService.addRelation(id, request, com.itops.ticket.security.SecurityUtils.getLoginUser()));
    }

    @DeleteMapping("/relations/{relationId}")
    @PreAuthorize("hasAuthority('cmdb:manage')")
    public Result<Void> deleteRelation(@PathVariable Long relationId) {
        cmdbService.deleteRelation(relationId, com.itops.ticket.security.SecurityUtils.getLoginUser());
        return Result.ok(null);
    }

    @GetMapping("/{id}/impact")
    @PreAuthorize("hasAuthority('cmdb:view')")
    public Result<Map<String, Object>> impact(@PathVariable Long id) {
        return Result.ok(cmdbService.impact(id));
    }

    @GetMapping("/by-biz")
    public Result<List<CiItem>> listByBiz(@RequestParam String bizType, @RequestParam Long bizId) {
        return Result.ok(cmdbService.listByBiz(bizType, bizId));
    }

    @PostMapping("/links")
    @PreAuthorize("hasAuthority('cmdb:manage') or hasAuthority('ticket:update') or hasAuthority('ticket:link')")
    public Result<CiLink> link(@RequestBody CmdbDtos.LinkRequest request) {
        return Result.ok(cmdbService.link(request));
    }

    @DeleteMapping("/links")
    @PreAuthorize("hasAuthority('cmdb:manage') or hasAuthority('ticket:update') or hasAuthority('ticket:link')")
    public Result<Void> unlink(@RequestParam Long ciId, @RequestParam String bizType, @RequestParam Long bizId) {
        cmdbService.unlink(ciId, bizType, bizId);
        return Result.ok(null);
    }
}
