package com.itops.ticket.controller;

import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.entity.AiInvocationLog;
import com.itops.ticket.service.AiLogService;
import com.itops.ticket.service.TicketAiService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** AI 可观测：调用日志查询 + 存量已解决工单批量写入向量库 */
@RestController
@RequestMapping("/api/admin/ai")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('audit:view')")
public class AiAdminController {

    private final AiLogService aiLogService;
    private final TicketAiService ticketAiService;

    @GetMapping("/logs")
    public Result<PageResult<AiInvocationLog>> logs(@RequestParam(required = false) String scene,
                                                    @RequestParam(defaultValue = "1") long page,
                                                    @RequestParam(defaultValue = "10") long size) {
        return Result.ok(aiLogService.page(scene, page, size));
    }

    @PostMapping("/reindex-tickets")
    public Result<Map<String, Object>> reindexTickets() {
        int indexed = ticketAiService.reindexSolvedTickets();
        return Result.ok(Map.of("indexed", indexed));
    }
}
