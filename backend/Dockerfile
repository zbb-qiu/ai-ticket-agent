# 后端镜像：多阶段构建（Maven 编译 → 精简 JRE 运行）
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
# 容器内走阿里云镜像，规避 Maven Central 在部分网络环境下拉取依赖极慢的问题
COPY docker-maven-settings.xml /tmp/settings.xml
COPY pom.xml .
COPY src ./src
RUN mvn -B -q -s /tmp/settings.xml clean package -DskipTests

FROM eclipse-temurin:17-jre
WORKDIR /app
ENV TZ=Asia/Shanghai
# 容器内固定堆大小，避免与同机 MySQL/RocketMQ 争抢内存
COPY --from=build /app/target/ticket-backend-1.0.0.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-Xms256m", "-Xmx512m", "-jar", "app.jar"]
