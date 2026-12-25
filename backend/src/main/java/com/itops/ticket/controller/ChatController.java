package com.itops.ticket.controller;

import com.itops.ticket.ratelimit.RateLimit;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.ChatAskRequest;
import com.itops.ticket.dto.ChatMessageVO;
import com.itops.ticket.entity.ChatSession;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.ChatService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.List;
import java.util.Map;

/**
 * AI 助手会话接口：会话 CRUD + 消息列表 + SSE 流式问答（落库）+ 赞踩反馈。
 */
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('chat:use')")
public class ChatController {

    private final ChatService chatService;

    @GetMapping("/sessions")
    public Result<List<ChatSession>> sessions(@RequestParam(required = false) String keyword) {
        return Result.ok(chatService.listSessions(SecurityUtils.getLoginUser().getId(), keyword));
    }

    @PostMapping("/sessions")
    public Result<ChatSession> createSession(@RequestBody(required = false) Map<String, String> body) {
        String title = body == null ? null : body.get("title");
        return Result.ok(chatService.createSession(SecurityUtils.getLoginUser().getId(), title));
    }

    @PatchMapping("/sessions/{id}")
    public Result<ChatSession> rename(@PathVariable Long id, @RequestBody Map<String, String> body) {
        return Result.ok(chatService.rename(SecurityUtils.getLoginUser().getId(), id, body.get("title")));
    }

    @DeleteMapping("/sessions/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        chatService.delete(SecurityUtils.getLoginUser().getId(), id);
        return Result.ok(null);
    }

    @GetMapping("/sessions/{id}/messages")
    public Result<List<ChatMessageVO>> messages(@PathVariable Long id) {
        return Result.ok(chatService.messages(SecurityUtils.getLoginUser().getId(), id));
    }

    /** 发送消息：同步阶段落库用户消息并校验归属，随后以 SSE 流式返回 AI 回答并在结束后落库 */
    @PostMapping(value = "/sessions/{id}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimit(key = "chat:ask", limit = 20, windowSeconds = 60, dimension = RateLimit.Dimension.USER)
    public ResponseEntity<StreamingResponseBody> ask(@PathVariable Long id, @Valid @RequestBody ChatAskRequest request,
                                                     @RequestHeader(value = "Authorization", required = false) String authorization) {
        // 透传用户 JWT 给 Agent：Agent 调工具时以当前用户身份查询，后端按该用户数据权限校验（避免内部 token 越权）
        String userToken = authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring(7).trim() : null;
        ChatService.PreparedChat prepared = chatService.prepare(id, request.getQuestion(), SecurityUtils.getLoginUser(), userToken);
        StreamingResponseBody stream = out -> chatService.streamAnswer(prepared, out);
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .header("Cache-Control", "no-cache")
                .header("X-Accel-Buffering", "no")
                .body(stream);
    }

    @PostMapping("/messages/{id}/feedback")
    public Result<Void> feedback(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
        chatService.feedback(SecurityUtils.getLoginUser().getId(), id, body.get("feedback"));
        return Result.ok(null);
    }
}
