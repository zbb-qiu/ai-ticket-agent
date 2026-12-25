package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.ai.AgentClient;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.ChatMessageVO;
import com.itops.ticket.entity.ChatMessage;
import com.itops.ticket.entity.ChatSession;
import com.itops.ticket.mapper.ChatMessageMapper;
import com.itops.ticket.mapper.ChatSessionMapper;
import com.itops.ticket.security.LoginUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 会话服务：会话 CRUD + 消息持久化 + 流式回答转发（解析 Agent SSE 并落库 assistant 消息）+ 赞踩反馈。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private static final String DEFAULT_TITLE = "新会话";
    private static final int HISTORY_LIMIT = 6;

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final ObjectMapper objectMapper;
    private final AgentClient agentClient;
    private final AiLogService aiLogService;

    // 必须显式 HTTP/1.1：Java HttpClient 默认 HTTP/2 会先发 h2c Upgrade，uvicorn 不支持导致请求体丢失（422）
    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    public List<ChatSession> listSessions(Long userId, String keyword) {
        return sessionMapper.selectList(new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getUserId, userId)
                .eq(ChatSession::getDeleted, 0)
                .like(StringUtils.hasText(keyword), ChatSession::getTitle, keyword == null ? null : keyword.trim())
                .orderByDesc(ChatSession::getUpdateTime)
                .orderByDesc(ChatSession::getId));
    }

    @Transactional
    public ChatSession createSession(Long userId, String title) {
        ChatSession session = new ChatSession();
        session.setUserId(userId);
        session.setTitle(StringUtils.hasText(title) ? truncate(title.trim(), 60) : DEFAULT_TITLE);
        session.setDeleted(0);
        session.setCreateTime(LocalDateTime.now());
        session.setUpdateTime(LocalDateTime.now());
        sessionMapper.insert(session);
        return session;
    }

    @Transactional
    public ChatSession rename(Long userId, Long id, String title) {
        if (!StringUtils.hasText(title)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "标题不能为空");
        }
        ChatSession session = requireOwned(userId, id);
        session.setTitle(truncate(title.trim(), 60));
        session.setUpdateTime(LocalDateTime.now());
        sessionMapper.updateById(session);
        return session;
    }

    @Transactional
    public void delete(Long userId, Long id) {
        requireOwned(userId, id);
        // 逻辑删除，保留消息便于审计
        sessionMapper.update(null, new LambdaUpdateWrapper<ChatSession>()
                .eq(ChatSession::getId, id)
                .eq(ChatSession::getUserId, userId)
                .set(ChatSession::getDeleted, 1)
                .set(ChatSession::getUpdateTime, LocalDateTime.now()));
    }

    public List<ChatMessageVO> messages(Long userId, Long sessionId) {
        requireOwned(userId, sessionId);
        return messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                        .eq(ChatMessage::getSessionId, sessionId)
                        .orderByAsc(ChatMessage::getId))
                .stream().map(this::toVO).toList();
    }

    public ChatSession requireOwned(Long userId, Long sessionId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || Integer.valueOf(1).equals(session.getDeleted())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会话不存在");
        }
        if (!session.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权访问该会话");
        }
        return session;
    }

    /** 发送消息前准备：校验归属、落库用户消息、组装历史上下文（同步阶段，失败可返回明确错误码） */
    @Transactional
    public PreparedChat prepare(Long sessionId, String question, LoginUser operator, String userToken) {
        ChatSession session = requireOwned(operator.getId(), sessionId);
        String text = question.trim();
        // 历史上下文取最近 6 条（在写入本条用户消息之前取）
        List<ChatMessage> recent = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT " + HISTORY_LIMIT));
        List<Map<String, String>> history = new ArrayList<>();
        for (int i = recent.size() - 1; i >= 0; i--) {
            ChatMessage m = recent.get(i);
            Map<String, String> item = new LinkedHashMap<>();
            item.put("role", m.getRole());
            item.put("content", m.getContent());
            history.add(item);
        }

        ChatMessage userMessage = new ChatMessage();
        userMessage.setSessionId(sessionId);
        userMessage.setRole("user");
        userMessage.setContent(text);
        userMessage.setFeedback(0);
        userMessage.setCreateTime(LocalDateTime.now());
        messageMapper.insert(userMessage);
        return new PreparedChat(sessionId, session.getTitle(), text, history, userToken);
    }

    /**
     * 流式转发 Agent /chat 的 SSE：边转发边累积 assistant 内容与引用来源，
     * 流结束后落库 assistant 消息、更新会话标题与时间。由 StreamingResponseBody 在异步线程执行。
     */
    public void streamAnswer(PreparedChat ctx, OutputStream out) {
        long start = System.currentTimeMillis();
        StringBuilder answer = new StringBuilder();
        List<Map<String, Object>> sources = new ArrayList<>();
        boolean success = true;
        String error = null;
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("question", ctx.question());
            payload.put("history", ctx.history());
            // 用户 JWT 透传给 Agent：Agent 工具调用时以用户身份请求后端（用户态鉴权）
            payload.put("user_token", ctx.userToken() == null ? "" : ctx.userToken());
            String body = objectMapper.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder(URI.create(agentClient.baseUrl() + "/chat"))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            String currentEvent = null;
            StringBuilder dataBuf = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                    if (line.isEmpty()) {
                        out.flush();
                        String evtError = handleEvent(currentEvent, dataBuf.toString(), answer, sources);
                        if (evtError != null) {
                            error = evtError;
                        }
                        currentEvent = null;
                        dataBuf.setLength(0);
                        continue;
                    }
                    if (line.startsWith("event:")) {
                        currentEvent = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        if (dataBuf.length() > 0) {
                            dataBuf.append('\n');
                        }
                        dataBuf.append(line.substring(5).trim());
                    }
                }
                out.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            success = false;
            error = "interrupted";
        } catch (Exception e) {
            success = false;
            error = e.getMessage();
            log.warn("转发 AI 对话失败: sessionId={}, reason={}", ctx.sessionId(), error);
            try {
                out.write("event: error\ndata: {\"message\":\"AI 服务暂不可用\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException ignored) {
                // 客户端已断开
            }
        }

        // 流结束：落库 assistant 消息（即使部分失败也保存已生成内容，避免用户看到的内容刷新后丢失）
        try {
            String content = answer.toString();
            if (!content.isBlank()) {
                ChatMessage assistant = new ChatMessage();
                assistant.setSessionId(ctx.sessionId());
                assistant.setRole("assistant");
                assistant.setContent(content);
                assistant.setSourcesJson(sources.isEmpty() ? null : objectMapper.writeValueAsString(sources));
                assistant.setFeedback(0);
                assistant.setModel(aiLogService.defaultModel());
                assistant.setLatencyMs((int) (System.currentTimeMillis() - start));
                assistant.setCreateTime(LocalDateTime.now());
                messageMapper.insert(assistant);
            }
            LambdaUpdateWrapper<ChatSession> update = new LambdaUpdateWrapper<ChatSession>()
                    .eq(ChatSession::getId, ctx.sessionId())
                    .set(ChatSession::getUpdateTime, LocalDateTime.now());
            if (DEFAULT_TITLE.equals(ctx.sessionTitle())) {
                // 首轮问答后自动用问题前 30 字命名会话
                update.set(ChatSession::getTitle, truncate(ctx.question(), 30));
            }
            sessionMapper.update(null, update);
            aiLogService.record("CHAT", String.valueOf(ctx.sessionId()), start, success && error == null, error);
        } catch (Exception e) {
            log.warn("保存 AI 回答失败: sessionId={}, reason={}", ctx.sessionId(), e.getMessage());
        }
    }

    /** 解析单个 SSE 事件：token 累加内容、sources 记录引用、done 兜底完整答案；返回 error 事件消息（无则 null） */
    private String handleEvent(String event, String data, StringBuilder answer, List<Map<String, Object>> sources) {
        if (event == null || data == null || data.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(data);
            switch (event) {
                case "token" -> {
                    if (node.has("text")) {
                        answer.append(node.get("text").asText());
                    }
                }
                case "sources" -> readSources(node.get("sources"), sources);
                case "done" -> {
                    if (answer.length() == 0 && node.has("answer")) {
                        answer.append(node.get("answer").asText());
                    }
                    if (sources.isEmpty()) {
                        readSources(node.get("sources"), sources);
                    }
                }
                case "error" -> {
                    return node.has("message") ? node.get("message").asText() : "AI 服务异常";
                }
                default -> {
                }
            }
        } catch (Exception e) {
            log.debug("忽略无法解析的 SSE 事件: event={}, reason={}", event, e.getMessage());
        }
        return null;
    }

    private void readSources(JsonNode node, List<Map<String, Object>> sources) {
        if (node == null || !node.isArray()) {
            return;
        }
        sources.clear();
        for (JsonNode item : node) {
            Map<String, Object> map = new LinkedHashMap<>();
            item.fields().forEachRemaining(entry -> map.put(entry.getKey(), entry.getValue().isNumber()
                    ? entry.getValue().numberValue() : entry.getValue().asText()));
            sources.add(map);
        }
    }

    @Transactional
    public void feedback(Long userId, Long messageId, Integer feedback) {
        if (feedback == null || feedback < 0 || feedback > 2) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "feedback 取值 0~2");
        }
        ChatMessage message = messageMapper.selectById(messageId);
        if (message == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "消息不存在");
        }
        requireOwned(userId, message.getSessionId());
        if (!"assistant".equals(message.getRole())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "只能对 AI 回答进行反馈");
        }
        messageMapper.update(null, new LambdaUpdateWrapper<ChatMessage>()
                .eq(ChatMessage::getId, messageId)
                .set(ChatMessage::getFeedback, feedback));
    }

    private ChatMessageVO toVO(ChatMessage message) {
        ChatMessageVO vo = new ChatMessageVO();
        vo.setId(message.getId());
        vo.setSessionId(message.getSessionId());
        vo.setRole(message.getRole());
        vo.setContent(message.getContent());
        vo.setFeedback(message.getFeedback());
        vo.setModel(message.getModel());
        vo.setLatencyMs(message.getLatencyMs());
        vo.setTotalTokens(message.getTotalTokens());
        vo.setCreateTime(message.getCreateTime());
        if (StringUtils.hasText(message.getSourcesJson())) {
            try {
                vo.setSources(objectMapper.readValue(message.getSourcesJson(), new TypeReference<List<Map<String, Object>>>() {
                }));
            } catch (Exception e) {
                vo.setSources(List.of());
            }
        } else {
            vo.setSources(List.of());
        }
        return vo;
    }

    private String truncate(String text, int max) {
        String clean = text.replaceAll("\\s+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max) + "…";
    }

    /** 流式回答上下文：会话 id、原标题（判断是否自动命名）、问题、历史消息、透传给 Agent 的用户 JWT */
    public record PreparedChat(Long sessionId, String sessionTitle, String question,
                               List<Map<String, String>> history, String userToken) {
    }
}
