package com.itops.ticket.webhook;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.Result;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.ratelimit.RateLimit;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/**
 * 告警 Webhook（v3.1-J + v3.2）：不走 JWT。
 * 鉴权两种方式：
 * 1) 推荐：X-Webhook-Signature: sha256=HMAC_SHA256(secret, timestamp + "." + rawBody) + X-Webhook-Timestamp（±5 分钟防重放），常量时间比较；
 * 2) 兼容：X-Webhook-Token 与 app.webhook.token 比对（无签名头时回退）。
 */
@RestController
@RequestMapping("/api/webhooks")
@RequiredArgsConstructor
public class WebhookController {

    private final WebhookService webhookService;
    private final ObjectMapper objectMapper;

    @Value("${app.webhook.token:dev-webhook-token-change-me}")
    private String expectedToken;

    @Value("${app.webhook.secret:dev-webhook-secret-change-me}")
    private String signingSecret;

    @Value("${app.webhook.signature-tolerance-seconds:300}")
    private long signatureToleranceSeconds;

    @PostMapping("/alerts")
    @RateLimit(key = "webhook:alerts", limit = 120, windowSeconds = 60)
    public Result<Map<String, Object>> alerts(
            @RequestHeader(value = "X-Webhook-Token", required = false) String token,
            @RequestHeader(value = "X-Webhook-Signature", required = false) String signature,
            @RequestHeader(value = "X-Webhook-Timestamp", required = false) String timestamp,
            @RequestBody(required = false) String rawBody) {
        String body = rawBody == null ? "" : rawBody;
        if (StringUtils.hasText(signature)) {
            verifySignature(signature, timestamp, body);
        } else if (!StringUtils.hasText(token)) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "缺少 X-Webhook-Signature 或 X-Webhook-Token 请求头");
        } else if (!token.equals(expectedToken)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "Webhook Token 不正确");
        }
        if (!StringUtils.hasText(body)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请求体不能为空");
        }
        Map<String, Object> parsed;
        try {
            parsed = objectMapper.readValue(body, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请求体不是合法 JSON");
        }
        return Result.ok(webhookService.handleAlerts(parsed));
    }

    private void verifySignature(String signature, String timestamp, String rawBody) {
        if (!StringUtils.hasText(timestamp)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "缺少 X-Webhook-Timestamp 请求头");
        }
        long ts;
        try {
            ts = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(ResultCode.FORBIDDEN, "Webhook 时间戳格式不正确");
        }
        // 时间戳窗口校验：防止抓包后无限期重放旧请求
        if (Math.abs(Instant.now().getEpochSecond() - ts) > signatureToleranceSeconds) {
            throw new BusinessException(ResultCode.FORBIDDEN, "Webhook 时间戳超出允许范围（疑似重放）");
        }
        String expected = "sha256=" + hmacHex(timestamp.trim() + "." + rawBody);
        // 常量时间比较，避免逐字节比较泄露签名前缀
        boolean match = MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        if (!match) {
            throw new BusinessException(ResultCode.FORBIDDEN, "Webhook 签名校验失败");
        }
    }

    private String hmacHex(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "Webhook 签名计算失败");
        }
    }
}
