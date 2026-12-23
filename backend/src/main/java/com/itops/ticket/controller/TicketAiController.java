package com.itops.ticket.controller;

import com.itops.ticket.common.Result;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.TicketAiService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 工单 AI 面板接口（详情页右侧）：处理建议 / 相似工单 / 摘要 / 回复草稿 */
@RestController
@RequestMapping("/api/tickets/{id}/ai")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('chat:use')")
public class TicketAiController {

    private final TicketAiService ticketAiService;

    @PostMapping("/suggestion")
    public Result<Map<String, Object>> suggestion(@PathVariable Long id) {
        return Result.ok(ticketAiService.suggestion(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/similar")
    public Result<List<Map<String, Object>>> similar(@PathVariable Long id) {
        return Result.ok(ticketAiService.similar(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/summary")
    public Result<Map<String, Object>> summary(@PathVariable Long id) {
        return Result.ok(ticketAiService.summary(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/reply-draft")
    public Result<Map<String, Object>> replyDraft(@PathVariable Long id) {
        return Result.ok(ticketAiService.replyDraft(id, SecurityUtils.getLoginUser()));
    }
}
