package com.itops.ticket.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * Redisson 客户端：单机模式连接 docker compose 的 Redis（宿主机端口 16379）。
 * 测试环境 app.cache.enabled=false 时不创建该 Bean，避免单测依赖 Redis。
 */
@Configuration
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(@Value("${app.redis.host}") String host,
                                         @Value("${app.redis.port}") int port,
                                         @Value("${app.redis.password:}") String password) {
        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://" + host + ":" + port)
                .setPassword(StringUtils.hasText(password) ? password : null)
                .setConnectionMinimumIdleSize(16)
                // 高并发下 Tomcat 线程多，连接池过小会让 Redis 操作排队；64 条连接足够单机压测
                .setConnectionPoolSize(64);
        return Redisson.create(config);
    }
}
