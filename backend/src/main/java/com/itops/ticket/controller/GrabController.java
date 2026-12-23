package com.itops.ticket.controller;

import com.itops.ticket.common.Result;
import com.itops.ticket.dto.GrabResponse;
import com.itops.ticket.grab.GrabService;
import com.itops.ticket.grab.GrabSseService;
import com.itops.ticket.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class GrabController {

    private final GrabService grabService;
    private final GrabSseService grabSseService;

    /** 抢单：同步返回预占结果，最终落库结果通过 SSE 推送（或前端轮询详情确认） */
    @PostMapping("/{id}/grab")
    public Result<GrabResponse> grab(@PathVariable Long id) {
        return Result.ok(grabService.grab(id, SecurityUtils.getLoginUser()));
    }

    /** SSE 订阅：按当前登录用户推送抢单最终结果（事件名 grab-result） */
    @GetMapping(value = "/grab/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        return grabSseService.subscribe(SecurityUtils.getLoginUser().getId());
    }
}
