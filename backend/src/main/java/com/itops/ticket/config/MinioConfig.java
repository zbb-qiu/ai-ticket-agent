package com.itops.ticket.config;

import io.minio.MinioClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MinIO 客户端。MinioClient 创建时不会发起网络连接，连接失败会在真正上传/下载时暴露，
 * 因此单测里即使没有 MinIO 也能正常启动上下文。
 */
@Configuration
public class MinioConfig {

    @Bean
    public MinioClient minioClient(@Value("${app.minio.endpoint}") String endpoint,
                                   @Value("${app.minio.access-key}") String accessKey,
                                   @Value("${app.minio.secret-key}") String secretKey) {
        return MinioClient.builder()
                .endpoint(endpoint)
                .credentials(accessKey, secretKey)
                .build();
    }
}
