package com.itops.ticket.webhook;

import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.Result;
import com.itops.ticket.common.ResultCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 告警 Webhook（v3.1-J）：不走 JWT，由 X-Webhook-Token 与 app.webhook.token 比对鉴权。
 */
@RestController
@RequestMapping("/api/webhooks")
@RequiredArgsConstructor
public class WebhookController {

    private final WebhookService webhookService;

    @Value("${app.webhook.token:dev-webhook-token-change-me}")
    private String expectedToken;

    @PostMapping("/alerts")
    public Result<Map<String, Object>> alerts(
            @RequestHeader(value = "X-Webhook-Token", required = false) String token,
            @RequestBody(required = false) Map<String, Object> body) {
        if (!StringUtils.hasText(token)) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "缺少 X-Webhook-Token 请求头");
        }
        if (!token.equals(expectedToken)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "Webhook Token 不正确");
        }
        return Result.ok(webhookService.handleAlerts(body));
    }
}
