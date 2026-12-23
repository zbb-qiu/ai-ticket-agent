package com.itops.ticket.ai;

import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.service.AiLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Python Agent 服务的 HTTP 客户端（分类、知识库、工单 AI 面板）；对话流式转发在 ChatService 里用 HttpClient 直通。
 * 每次调用记录 ai_invocation_log（耗时/成功/错误），便于可观测。
 */
@Slf4j
@Component
public class AgentClient {

    private final RestClient restClient;
    private final String baseUrl;
    private final AiLogService aiLogService;

    public AgentClient(@Value("${app.agent.base-url}") String baseUrl,
                       @Value("${app.agent.internal-token}") String internalToken,
                       AiLogService aiLogService) {
        this.baseUrl = baseUrl;
        this.aiLogService = aiLogService;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        // 分类/建议/摘要包含大模型调用，读超时放宽到 60s
        factory.setReadTimeout(60000);
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", internalToken)
                .build();
    }

    public String baseUrl() {
        return baseUrl;
    }

    public ClassifyResult classify(String title, String description) {
        long start = System.currentTimeMillis();
        try {
            ClassifyResult result = restClient.post()
                    .uri("/classify")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("title", title == null ? "" : title,
                            "description", description == null ? "" : description))
                    .retrieve()
                    .body(ClassifyResult.class);
            if (result == null) {
                throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "AI 服务返回为空");
            }
            aiLogService.record("CLASSIFY", null, start, true, null);
            return result;
        } catch (RestClientException e) {
            aiLogService.record("CLASSIFY", null, start, false, e.getMessage());
            log.warn("调用 Agent /classify 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "AI 服务暂不可用");
        }
    }

    // ---------- 知识库 ----------

    public Map<String, Object> addDocument(String docName, String content) {
        return addDocument(docName, content, null, null);
    }

    public Map<String, Object> addDocument(String docName, String content, Long docId, String category) {
        long start = System.currentTimeMillis();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("doc_name", docName);
        payload.put("content", content);
        if (docId != null) {
            payload.put("doc_id", docId);
        }
        if (category != null) {
            payload.put("category", category);
        }
        try {
            Map<String, Object> result = postMap("/kb/documents", payload);
            aiLogService.record("KB_INDEX", String.valueOf(docId), start, true, null);
            return result;
        } catch (RestClientException e) {
            aiLogService.record("KB_INDEX", String.valueOf(docId), start, false, e.getMessage());
            log.warn("调用 Agent /kb/documents 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "知识库服务暂不可用");
        }
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> listDocuments() {
        try {
            Map<String, Object> body = restClient.get().uri("/kb/documents").retrieve().body(Map.class);
            if (body == null || body.get("documents") == null) {
                return Collections.emptyList();
            }
            return (List<Map<String, Object>>) body.get("documents");
        } catch (RestClientException e) {
            log.warn("调用 Agent GET /kb/documents 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "知识库服务暂不可用");
        }
    }

    public Map<String, Object> deleteDocument(String docName) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> result = restClient.delete()
                    .uri(uriBuilder -> uriBuilder.path("/kb/documents/{name}").build(docName))
                    .retrieve()
                    .body(Map.class);
            aiLogService.record("KB_DELETE", docName, start, true, null);
            return result == null ? Collections.emptyMap() : result;
        } catch (RestClientException e) {
            aiLogService.record("KB_DELETE", docName, start, false, e.getMessage());
            log.warn("调用 Agent DELETE /kb/documents 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "知识库服务暂不可用");
        }
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> kbSearch(String question, int topK) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> body = postMap("/kb/search", Map.of("question", question, "top_k", topK));
            aiLogService.record("KB_SEARCH", null, start, true, null);
            Object hits = body.get("hits");
            return hits instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
        } catch (RestClientException e) {
            aiLogService.record("KB_SEARCH", null, start, false, e.getMessage());
            log.warn("调用 Agent /kb/search 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "知识库服务暂不可用");
        }
    }

    // ---------- 工单 AI 面板 ----------

    public Map<String, Object> indexTicket(Long ticketId, String title, String content) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> result = postMap("/tickets/index", Map.of(
                    "ticket_id", ticketId, "title", title == null ? "" : title, "content", content == null ? "" : content));
            aiLogService.record("TICKET_INDEX", String.valueOf(ticketId), start, true, null);
            return result;
        } catch (RestClientException e) {
            aiLogService.record("TICKET_INDEX", String.valueOf(ticketId), start, false, e.getMessage());
            log.warn("调用 Agent /tickets/index 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "AI 服务暂不可用");
        }
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> similarTickets(String title, String description, int topK) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> body = postMap("/ticket/similar", Map.of(
                    "title", title == null ? "" : title, "description", description == null ? "" : description, "top_k", topK));
            aiLogService.record("SIMILAR", null, start, true, null);
            Object similar = body.get("similar");
            return similar instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
        } catch (RestClientException e) {
            aiLogService.record("SIMILAR", null, start, false, e.getMessage());
            log.warn("调用 Agent /ticket/similar 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "AI 服务暂不可用");
        }
    }

    public Map<String, Object> suggestion(String title, String description, String category) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> result = postMap("/ticket/suggestion", Map.of(
                    "title", title == null ? "" : title,
                    "description", description == null ? "" : description,
                    "category", category == null ? "" : category));
            aiLogService.record("SUGGESTION", null, start, true, null);
            return result;
        } catch (RestClientException e) {
            aiLogService.record("SUGGESTION", null, start, false, e.getMessage());
            log.warn("调用 Agent /ticket/suggestion 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "AI 服务暂不可用");
        }
    }

    public Map<String, Object> summarize(String title, String description) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> result = postMap("/ticket/summary", Map.of(
                    "title", title == null ? "" : title, "description", description == null ? "" : description));
            aiLogService.record("SUMMARY", null, start, true, null);
            return result;
        } catch (RestClientException e) {
            aiLogService.record("SUMMARY", null, start, false, e.getMessage());
            log.warn("调用 Agent /ticket/summary 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "AI 服务暂不可用");
        }
    }

    public Map<String, Object> replyDraft(String title, String description, String category, String conversation) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("title", title == null ? "" : title);
            payload.put("description", description == null ? "" : description);
            payload.put("category", category == null ? "" : category);
            payload.put("conversation", conversation == null ? "" : conversation);
            Map<String, Object> result = postMap("/ticket/reply-draft", payload);
            aiLogService.record("REPLY_DRAFT", null, start, true, null);
            return result;
        } catch (RestClientException e) {
            aiLogService.record("REPLY_DRAFT", null, start, false, e.getMessage());
            log.warn("调用 Agent /ticket/reply-draft 失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "AI 服务暂不可用");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> postMap(String uri, Map<String, Object> payload) {
        Map<String, Object> result = restClient.post()
                .uri(uri)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(Map.class);
        return result == null ? Collections.emptyMap() : result;
    }
}
