package com.itops.ticket.ratelimit;

import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 限流切面：解析限流主体（IP / 用户 / 全局）后调用 {@link RateLimitService}，超限抛出 42900。
 * 优先级高于方法安全拦截器，避免被限流请求先进入业务逻辑。
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class RateLimitAspect {

    private final RateLimitService rateLimitService;

    /** 测试/应急可关闭限流切面；RateLimitService 本身仍可单测 */
    @Value("${app.rate-limit.enabled:true}")
    private boolean enabled;

    @Around("@annotation(rateLimit)")
    public Object around(ProceedingJoinPoint joinPoint, RateLimit rateLimit) throws Throwable {
        if (!enabled) {
            return joinPoint.proceed();
        }
        String subject = resolveSubject(rateLimit.dimension());
        String key = rateLimit.key() + ":" + subject;
        if (!rateLimitService.tryAcquire(key, rateLimit.limit(), rateLimit.windowSeconds())) {
            throw new BusinessException(ResultCode.RATE_LIMITED,
                    "请求过于频繁，请 " + rateLimit.windowSeconds() + " 秒后再试");
        }
        return joinPoint.proceed();
    }

    private String resolveSubject(RateLimit.Dimension dimension) {
        if (dimension == RateLimit.Dimension.GLOBAL) {
            return "global";
        }
        if (dimension == RateLimit.Dimension.USER) {
            try {
                return "u" + SecurityUtils.getLoginUser().getId();
            } catch (Exception ignored) {
                // 未登录场景回退 IP
            }
        }
        return clientIp();
    }

    private String clientIp() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return "unknown";
        }
        HttpServletRequest request = attrs.getRequest();
        // 优先取反向代理链路的第一个地址（Nginx 场景下 remoteAddr 恒为容器网关）
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp)) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }
}
