package com.itops.ticket.grab;

import com.itops.ticket.dto.GrabResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * SSE 推送：按 userId 维护连接（同一用户可能开多个页签），消费落库成功后推送最终抢单结果。
 * 连接断开/超时/异常时自动清理，避免 emitter 泄漏。
 */
@Slf4j
@Component
public class GrabSseService {

    private static final long EMITTER_TIMEOUT_MILLIS = 5 * 60 * 1000L;

    private final Map<Long, List<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public SseEmitter subscribe(Long userId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MILLIS);
        emitters.computeIfAbsent(userId, key -> new CopyOnWriteArrayList<>()).add(emitter);
        Runnable cleanup = () -> remove(userId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(e -> cleanup.run());
        try {
            emitter.send(SseEmitter.event().name("connected").data("connected"));
        } catch (IOException e) {
            cleanup.run();
        }
        log.info("SSE 订阅建立: userId={}, 当前连接数={}", userId, emitters.getOrDefault(userId, List.of()).size());
        return emitter;
    }

    public void sendResult(Long userId, GrabResultVO result) {
        List<SseEmitter> list = emitters.get(userId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("grab-result").data(result, MediaType.APPLICATION_JSON));
            } catch (Exception e) {
                // 客户端已断开：清理该连接，不影响其他连接
                remove(userId, emitter);
            }
        }
    }

    private void remove(Long userId, SseEmitter emitter) {
        List<SseEmitter> list = emitters.get(userId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emitters.remove(userId);
            }
        }
    }
}
