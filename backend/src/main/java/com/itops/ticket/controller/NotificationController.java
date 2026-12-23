package com.itops.ticket.controller;

import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.entity.Notification;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.NotificationService;
import com.itops.ticket.service.SseHub;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;
    private final SseHub sseHub;

    @GetMapping
    public Result<PageResult<Notification>> page(@RequestParam(defaultValue = "1") long page,
                                                 @RequestParam(defaultValue = "10") long size,
                                                 @RequestParam(required = false) Boolean unreadOnly) {
        return Result.ok(notificationService.page(SecurityUtils.getLoginUser().getId(), page, size, unreadOnly));
    }

    @GetMapping("/unread-count")
    public Result<Long> unreadCount() {
        return Result.ok(notificationService.unreadCount(SecurityUtils.getLoginUser().getId()));
    }

    @PostMapping("/read")
    public Result<Void> read(@RequestBody Map<String, List<Long>> body) {
        notificationService.markRead(SecurityUtils.getLoginUser().getId(), body.get("ids"));
        return Result.ok(null);
    }

    @PostMapping("/read-all")
    public Result<Void> readAll() {
        notificationService.markAllRead(SecurityUtils.getLoginUser().getId());
        return Result.ok(null);
    }

    /** SSE 实时通知：新通知事件名 notification，数据为 Notification JSON */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        return sseHub.subscribe(SecurityUtils.getLoginUser().getId());
    }
}
