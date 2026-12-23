package com.itops.ticket.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.TicketQuery;
import com.itops.ticket.entity.KbDocument;
import com.itops.ticket.mapper.KbDocumentMapper;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 全局搜索：按数据权限搜索工单标题 + 知识库文档名 */
@RestController
@RequestMapping("/api/search")
@RequiredArgsConstructor
public class SearchController {

    private final TicketService ticketService;
    private final KbDocumentMapper kbDocumentMapper;

    @GetMapping
    public Result<Map<String, Object>> search(@RequestParam String keyword) {
        Map<String, Object> result = new LinkedHashMap<>();
        String kw = keyword == null ? "" : keyword.trim();
        if (!StringUtils.hasText(kw)) {
            result.put("tickets", List.of());
            result.put("documents", List.of());
            return Result.ok(result);
        }
        TicketQuery query = new TicketQuery();
        query.setKeyword(kw);
        query.setSize(5);
        result.put("tickets", ticketService.page(query, SecurityUtils.getLoginUser()).getRecords());
        result.put("documents", kbDocumentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getStatus, 1)
                .like(KbDocument::getDocName, kw)
                .orderByDesc(KbDocument::getUpdateTime)
                .last("LIMIT 5")));
        return Result.ok(result);
    }
}
