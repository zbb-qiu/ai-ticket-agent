# 架构与核心时序（v2.0）

> 本文用 Mermaid 描述系统架构、数据模型、状态机与关键链路时序。GitHub / Typora / VS Code 均可直接渲染。

## 一、系统架构

```mermaid
flowchart TB
    subgraph Client["浏览器"]
        FE["Vue3 + Ant Design Vue 4<br/>ant-design-x-vue + ECharts<br/>Pinia / Router / v-perm"]
    end

    subgraph Edge["接入层"]
        NGINX["Nginx<br/>静态资源 + /api 反向代理<br/>SSE 关闭缓冲"]
    end

    subgraph App["应用层"]
        BE["Spring Boot 3.5 后端<br/>JWT 鉴权 + @PreAuthorize<br/>TicketService / SlaService / ChatService<br/>StatsService / NotificationService"]
        AG["Python AI Agent<br/>FastAPI + LangGraph<br/>RAG / 分类 / 工单 AI 面板"]
    end

    subgraph Data["数据与中间件"]
        MYSQL[(MySQL 8<br/>工单/用户/权限/会话/审计)]
        REDIS[(Redis 7<br/>缓存/分布式锁/幂等键/待落库)]
        MQ[[RocketMQ 5<br/>分类/抢单/SLA 延时]]
        MINIO[(MinIO<br/>附件)]
        QDRANT[(Qdrant<br/>稠密+BM25 稀疏向量)]
    end

    LLM["阿里云百炼<br/>DeepSeek + Embedding"]

    FE -->|HTTP / SSE| NGINX
    NGINX -->|/api| BE
    BE --> MYSQL
    BE --> REDIS
    BE --> MQ
    BE --> MINIO
    BE -->|HTTP 内部调用 X-Internal-Token| AG
    AG --> QDRANT
    AG --> LLM
    AG -->|工具调用 查工单/用户| BE
    MQ -->|分类结果/抢单落库/SLA 预警超时| BE
```

### 后端分层与模块

```mermaid
flowchart LR
    C[controller] --> S[service]
    S --> M[mapper / MyBatis-Plus]
    S --> X[grab / sla / ai / chat 子模块]
    X --> M
    C --> SEC[security<br/>JwtFilter + LoginUser + PermCatalog]
    SEC --> S
    S --> REDIS[(RedisTicketCache / Redisson)]
    S --> MQ[[RocketMQ Producer/Consumer]]
```

- `controller`：REST 接口，动作接口用 `@PreAuthorize("hasAuthority('...')")` 声明权限点；
- `service`：业务编排与数据权限（`resolveScope / applyScope / assertCanView`）；
- `grab`：抢单预占（Redis 锁 + 幂等 + pending）与异步落库（RocketMQ 消费 + 条件更新 + 死信消费者）；
- `sla`：策略匹配、延时消息生产/消费、定时兜底扫描、自动验收；
- `ai`：Agent 客户端（分类/检索/工单 AI 面板/索引）、分类消费者；
- `chat`：会话与消息持久化、SSE 转发与落库、赞踩反馈；
- `security`：JWT 过滤器（解析 `perms`/`deptId`）、权限点目录 `PermCatalog`、`PermService`。

---

## 二、数据模型（v2 核心表）

```mermaid
erDiagram
    DEPARTMENT ||--o{ USER : "归属"
    DEPARTMENT ||--o{ TICKET : "处理组"
    USER ||--o{ TICKET : "创建/处理"
    TICKET ||--o{ TICKET_COMMENT : "评论"
    TICKET ||--o{ TICKET_OPERATION_LOG : "处理记录"
    TICKET ||--o{ TICKET_ATTACHMENT : "附件"
    TICKET ||--o| TICKET_SLA_POLICY : "匹配策略"
    USER ||--o{ NOTIFICATION : "通知"
    USER ||--o{ CHAT_SESSION : "会话"
    CHAT_SESSION ||--o{ CHAT_MESSAGE : "消息"
    USER ||--o{ KB_DOCUMENT : "上传"
    SYS_ROLE ||--o{ SYS_ROLE_PERMISSION : "角色权限"
    SYS_PERMISSION ||--o{ SYS_ROLE_PERMISSION : "权限点"

    USER {
        bigint id PK
        varchar username
        int role "0管理员 1主管 2工程师 3员工"
        bigint dept_id FK
        varchar nickname
        tinyint enabled
    }
    TICKET {
        bigint id PK
        varchar title
        text description
        tinyint priority
        tinyint status "0待处理 1处理中 2待验收 3已解决 4已关闭"
        varchar category
        bigint creator_id FK
        bigint handler_id FK
        bigint group_id FK
        datetime due_time
        datetime first_response_time
        datetime resolved_time
        tinyint sla_status "0正常 1预警 2超时"
        tinyint satisfaction
        int reopen_count
        varchar source
        varchar ai_summary
    }
    TICKET_COMMENT {
        bigint id PK
        bigint ticket_id FK
        bigint user_id FK
        tinyint internal "1内部备注"
        varchar content
    }
    CHAT_SESSION {
        bigint id PK
        bigint user_id FK
        varchar title
        tinyint deleted
    }
    CHAT_MESSAGE {
        bigint id PK
        bigint session_id FK
        varchar role
        text content
        json sources_json
        tinyint feedback "0无 1赞 2踩"
        int latency_ms
        int total_tokens
    }
    KB_DOCUMENT {
        bigint id PK
        varchar doc_name
        varchar category
        tinyint status
        int version
        int chunk_count
        mediumtext content
    }
```

> 完整建表语句见 `deploy/init.sql`（v1）与 `deploy/migration_v2.sql`（v2 增量，幂等）。

---

## 三、工单状态机

```mermaid
stateDiagram-v2
    [*] --> 待处理: create
    待处理 --> 处理中: assign / grab
    处理中 --> 待验收: resolve
    待验收 --> 处理中: reject
    待验收 --> 已解决: accept / 超3天自动验收
    已解决 --> 已关闭: close
    已解决 --> 处理中: reopen(7天内, reopen_count+1)
    已关闭 --> 处理中: reopen(7天内, reopen_count+1)
    待处理 --> 已关闭: cancel(close)
    已解决 --> 已解决: rate(1~5星)
    已关闭 --> 已关闭: rate(1~5星)
```

- 所有状态迁移使用条件更新（`WHERE id=? AND status=?`），影响行数为 0 时返回 `状态已变更，请刷新后重试`；
- 重开期限 7 天，按 `resolved_time`（无则 `update_time`）计算。

---

## 四、抢单时序（Redis 预占 + MQ 异步落库）

```mermaid
sequenceDiagram
    autonumber
    participant E as 工程师前端
    participant B as TicketController / GrabService
    participant R as Redis
    participant MQ as RocketMQ
    participant C as GrabConsumer / GrabPersistService
    participant DB as MySQL
    participant N as NotificationService(SSE)

    E->>B: POST /api/tickets/{id}/grab
    B->>B: 校验 ticket:grab 权限 + 工程师角色 + 组隔离（回源 DB）
    B->>R: 幂等检查 grab:idem:{ticketId}:{userId}
    B->>R: Redisson tryLock grab:lock:{ticketId}（等待 200ms，看门狗续期）
    B->>R: 读 ticket:status:{id} 判断是否待处理（缺失回源 DB）
    B->>R: 写 grab:pending:{ticketId} 预占 + 标记幂等键
    B-->>E: 200 {code:0, message:"抢单成功，落库处理中", traceId}
    B->>MQ: 发送 GrabMessage(ticketId,userId,traceId)
    MQ->>C: 投递消息
    C->>DB: 条件更新 status 0→1、handler_id、first_response_time；写 GRAB 日志
    alt 更新成功
        C->>R: 删除 grab:pending、删除详情缓存 ticket:detail:v2:{id}
        C->>N: 写通知表 + SSE 推送报单人
        C->>DB: 写审计/统计缓存失效
    else 已被他人处理
        C->>R: 清理 pending；冲突消息按幂等/冲突处理
    end
    E->>B: 轮询/刷新详情（最终一致看到 处理中 + 处理人）
```

---

## 五、SLA 双保险

```mermaid
flowchart LR
    A[创建工单] --> B[按优先级匹配 ticket_sla_policy]
    B --> C[写 due_time / sla_policy_id]
    C --> D[发送 RocketMQ 延时消息<br/>先到 warnTime，链式重投到 dueTime]
    C --> E[@Scheduled 每 60s 扫描兜底]
    D --> F{SLA 事件处理}
    E --> F
    F -->|到期前预警| G[条件更新 sla_status 0→1<br/>通知处理人/主管 + 审计]
    F -->|超过解决时限| H[条件更新 sla_status →2<br/>通知处理人/主管/报单人 + 审计]
    F -->|待验收超 3 天| I[自动验收 2→3]
    F -->|已解决/关闭| J[不再升级]
```

---

## 六、AI 对话流式落库时序

```mermaid
sequenceDiagram
    autonumber
    participant U as 前端 AI 助手
    participant B as ChatController / ChatService
    participant DB as MySQL
    participant A as Python Agent
    participant Q as Qdrant
    participant L as 大模型

    U->>B: POST /api/chat/sessions/{id}/messages (Accept: text/event-stream)
    B->>DB: 校验会话归属、写入 user 消息、取最近 6 条历史
    B->>A: POST /chat {question, history}
    A->>Q: 混合检索（dense + BM25 RRF，kind=kb）
    Q-->>A: Top-K 片段
    A->>L: 拼 Prompt（系统提示 + 知识库上下文 + 历史 + 问题）
    L-->>A: 流式 token
    A-->>B: SSE event: sources / token... / done
    B-->>U: 原样转发 SSE
    B->>DB: 累积 answer/sources 落库 chat_message（role=assistant）
    B->>DB: 写 ai_invocation_log（模型/耗时/token/成功）
    B->>DB: 首条消息后按问题前 30 字自动命名会话
    U->>B: POST /api/chat/messages/{id}/feedback {feedback: 1|2|0}
    B->>DB: 更新 chat_message.feedback
```

---

## 七、权限与数据权限

```mermaid
flowchart LR
    L[登录 /api/auth/login] --> J[JWT 签发<br/>sub/username/role/deptId/perms]
    J --> F[JwtAuthenticationFilter<br/>解析 claims → LoginUser]
    F --> P[接口 @PreAuthorize<br/>hasAuthority 权限点]
    F --> S[Service 数据范围 scope]
    S --> S1[mine: 我创建或我处理]
    S --> S2[group: 本组或未分组]
    S --> S3[all: 全局 需 ticket:view:all]
    S --> S4[pool: 待处理且本组/未分组 仅工程师]
```

- 角色权限点存于 `sys_role_permission`，管理员在「管理后台 → 角色权限」调整后，用户重新登录刷新 JWT 生效；
- 越权统一返回业务码 `40300`，未登录/令牌失效返回 `40100`。

---

## 八、部署拓扑（Docker Compose）

```mermaid
flowchart LR
    subgraph compose["docker compose (deploy/)"]
        F[ticket-frontend<br/>Nginx :8088]
        B[ticket-backend<br/>:8080]
        A[ticket-agent<br/>:8000]
        M[(ticket-mysql<br/>:13306→3306)]
        R[(ticket-redis<br/>:16379→6379)]
        N[rocketmq-namesrv :9876<br/>rocketmq-broker :10911]
        O[(ticket-minio :9000/9001)]
        Q[(ticket-qdrant :6333)]
    end
    F -->|/api| B
    B --> M
    B --> R
    B --> N
    B --> O
    B --> A
    A --> Q
```
