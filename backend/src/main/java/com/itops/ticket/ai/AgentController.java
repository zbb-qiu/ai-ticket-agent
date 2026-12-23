package com.itops.ticket.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 对话代理：POST /api/agent/chat → 转发 Python Agent /chat，把 SSE 流原样透传给前端。
 * 用 Java HttpClient 直通而不是 RestClient，避免把流式响应整体缓冲后再返回。
 */
@Slf4j
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private final AgentClient agentClient;
    private final ObjectMapper objectMapper;

    // 必须显式 HTTP/1.1：Java HttpClient 默认 HTTP/2，会先发 h2c Upgrade，uvicorn 不支持导致请求体丢失（422）
    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> chat(@RequestBody ChatRequest request) throws IOException {
        if (request == null || !StringUtils.hasText(request.question())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "问题不能为空");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("question", request.question().trim());
        payload.put("history", request.history() == null ? List.of() : request.history());
        String body = objectMapper.writeValueAsString(payload);

        StreamingResponseBody stream = out -> {
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(agentClient.baseUrl() + "/chat"))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            try {
                HttpResponse<InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = response.body()) {
                    in.transferTo(out);
                    out.flush();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                // 响应已开始输出，无法再改 HTTP 状态码，写一个 SSE error 事件让前端能提示
                log.warn("转发 AI 对话失败: {}", e.getMessage());
                out.write("event: error\ndata: {\"message\":\"AI 服务暂不可用\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        };
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .header("Cache-Control", "no-cache")
                .body(stream);
    }

    public record ChatRequest(String question, List<Map<String, String>> history) {
    }
}
