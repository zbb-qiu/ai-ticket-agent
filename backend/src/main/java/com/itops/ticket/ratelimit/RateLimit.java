package com.itops.ticket.ratelimit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口限流注解：基于 Redis ZSET 滑动窗口（Lua 原子执行），Redis 不可用时降级为本地固定窗口。
 * 例：@RateLimit(key = "login", limit = 30, windowSeconds = 60, dimension = Dimension.IP)
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {

    /** 限流维度前缀，最终 key = prefix:subject */
    String key();

    /** 窗口内允许的最大请求数 */
    int limit();

    /** 窗口长度（秒） */
    int windowSeconds() default 60;

    /** 限流主体：IP / USER / GLOBAL */
    Dimension dimension() default Dimension.IP;

    enum Dimension {
        IP, USER, GLOBAL
    }
}
