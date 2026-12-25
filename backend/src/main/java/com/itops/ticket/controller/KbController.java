package com.itops.ticket.controller;

import com.itops.ticket.common.Result;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.KbService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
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
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * 知识库管理：列表/检索（kb:view），上传/启停/重索引/删除（kb:manage）。
 */
@RestController
@RequestMapping("/api/kb")
@RequiredArgsConstructor
public class KbController {

    private final KbService kbService;

    @GetMapping("/documents")
    @PreAuthorize("hasAuthority('kb:view')")
    public Result<List<Map<String, Object>>> list() {
        return Result.ok(kbService.list());
    }

    /** 知识缺口列表（v3.3）：AI 未命中/低置信度的问题（仅知识审核/运营人员可见） */
    @GetMapping("/gaps")
    @PreAuthorize("hasAuthority('kb:review')")
    public Result<List<Map<String, Object>>> gaps(@RequestParam(defaultValue = "50") int limit) {
        return Result.ok(kbService.gaps(limit));
    }

    @PostMapping("/gaps/{id}/resolved")
    @PreAuthorize("hasAuthority('kb:manage')")
    public Result<Map<String, Object>> resolveGap(@PathVariable Long id) {
        return Result.ok(kbService.resolveGap(id, SecurityUtils.getLoginUser()));
    }

    /** 待审核知识草稿（v3.1-K） */
    @GetMapping("/drafts")
    @PreAuthorize("hasAuthority('kb:review')")
    public Result<List<Map<String, Object>>> drafts() {
        return Result.ok(kbService.drafts());
    }

    @PostMapping("/documents/{id}/approve")
    @PreAuthorize("hasAuthority('kb:review')")
    public Result<Map<String, Object>> approve(@PathVariable Long id) {
        return Result.ok(kbService.approve(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/documents/{id}/reject")
    @PreAuthorize("hasAuthority('kb:review')")
    public Result<Map<String, Object>> reject(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        String remark = body == null || body.get("remark") == null ? null : String.valueOf(body.get("remark"));
        return Result.ok(kbService.reject(id, remark, SecurityUtils.getLoginUser()));
    }

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('kb:manage')")
    public Result<Map<String, Object>> upload(@RequestParam(value = "file", required = false) MultipartFile file,
                                              @RequestParam(value = "category", required = false) String category)
            throws IOException {
        byte[] bytes = file == null || file.isEmpty() ? new byte[0] : file.getBytes();
        String name = file == null ? null : file.getOriginalFilename();
        return Result.ok(kbService.upload(name, bytes, category, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/documents/{id}/status")
    @PreAuthorize("hasAuthority('kb:manage')")
    public Result<Map<String, Object>> setStatus(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
        Integer status = body.get("status");
        return Result.ok(kbService.setStatus(id, status == null ? 1 : status));
    }

    @PostMapping("/documents/{id}/reindex")
    @PreAuthorize("hasAuthority('kb:manage')")
    public Result<Map<String, Object>> reindex(@PathVariable Long id) {
        return Result.ok(kbService.reindex(id));
    }

    @DeleteMapping("/documents/{id}")
    @PreAuthorize("hasAuthority('kb:manage')")
    public Result<Void> delete(@PathVariable Long id) {
        kbService.delete(id);
        return Result.ok(null);
    }

    /** 检索测试：输入问题看 Top-K 片段与得分 */
    @PostMapping("/search")
    @PreAuthorize("hasAuthority('kb:view')")
    public Result<List<Map<String, Object>>> search(@RequestBody Map<String, Object> body) {
        String question = body.get("question") == null ? "" : String.valueOf(body.get("question"));
        int topK = body.get("topK") instanceof Number n ? n.intValue() : 5;
        return Result.ok(kbService.search(question, topK));
    }
}
