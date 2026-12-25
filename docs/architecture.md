# 架构与核心时序（v3.1）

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
- `security`：JWT 过滤器（解析 `perms`/`deptId`）、权限点目录 `PermCatalog`、`PermService`；
- **v3 新增模块包**：`problem`（问题单）、`approval`（审批引擎 + `ApprovalCallback` SPI）、`change`（变更单，实现回调）、`cmdb`（配置项、关系、BFS 成环与影响分析）、`catalog`（服务目录与动态表单校验）、`automation`（规则引擎与执行日志）、`oncall`（排班、技能、智能派单选人）、`webhook`（告警接入与去重）。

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

---

## 九、v3 业务扩展架构（v3.0 四件套 + v3.1 平台能力）

### 9.1 新增数据表（18 张，见 `deploy/migration_v3.sql`）

| 域 | 表 | 说明 |
|---|---|---|
| 问题 | `problem`、`problem_ticket` | 问题单（根因/规避/已知错误）与关联工单多对多 |
| 审批 | `approval_template`、`approval_template_node`、`approval_instance`、`approval_task`、`approval_record` | 模板/节点/实例/任务/留痕五表，节点串行 |
| 变更 | `change_request` | 状态 0 草稿 / 1 待审批 / 2 已批准 / 3 实施中 / 4 已完成 / 5 已驳回 / 6 已取消，关联审批实例与影响 CI |
| CMDB | `ci_item`、`ci_relation`、`ci_link` | 配置项、CI 间有向关系（0~3）、CI 与工单/变更统一关联 |
| 服务目录 | `service_catalog` | 目录项（分类、默认优先级/处理组、`form_schema` JSON） |
| 自动化 | `automation_rule`、`automation_log` | 规则（触发器/条件 JSON/动作 JSON）与执行日志（唯一键 `rule_id+ticket_id+trigger_event` 幂等） |
| 值班技能 | `user_skill`、`oncall_schedule`、`category_skill` | 技能标签（1~3 级）、排班（日期 + 起止时间）、分类→技能映射 |
| 关联 | `ticket_relation` | 工单间关系 0 关联 / 1 重复 / 2 被阻塞；另有 `ticket.parent_id`、`ticket.merge_into_id` 列 |
| 存量扩展 | `ticket.catalog_id/form_data/parent_id/merge_into_id/alert_key`；`kb_document.review_status/source_type/source_id/reviewer_id/review_remark` | 幂等 `add_col` 存储过程补列 |

### 9.2 审批回调时序（变更单接入审批引擎）

```mermaid
sequenceDiagram
    participant U as 提交人
    participant CS as ChangeService
    participant AS as ApprovalService
    participant DB as MySQL
    participant CB as ApprovalCallback(ChangeService)

    U->>CS: POST /api/changes/{id}/submit
    CS->>CS: 校验 changeType≠2(普通/标准) 需 ≥2 节点模板
    CS->>AS: start(bizType=CHANGE, bizId, templateId)
    AS->>DB: 写 approval_instance + 首个节点 approval_task
    CS->>DB: change_request.status = 1(待审批)
    U->>AS: POST /api/approvals/tasks/{taskId}/approve
    AS->>DB: 条件更新任务状态(防并发重复审批) + 写 approval_record
    alt 还有下一节点
        AS->>DB: 生成下一节点 approval_task
    else 全部节点通过
        AS->>DB: instance.status = APPROVED
        AS->>CB: onApproved(instance)
        CB->>DB: change_request.status = 2(已批准)
    end
    Note over AS,CB: ApprovalService 注入 ObjectProvider&lt;ApprovalCallback&gt;<br/>按 orderedStream 回调，避免与 ChangeService 循环依赖
```

### 9.3 自动化事件流

```mermaid
flowchart LR
    T1[TicketService.create<br/>MQ 关闭时] --> E[AutomationService.onEvent]
    T2[分类消费者 applyClassifyResult<br/>MQ 开启时触发 TICKET_CREATED] --> E
    T3[TicketService.resolve] -->|TICKET_RESOLVED| E
    T4[TicketService.close 非取消] -->|TICKET_CLOSED| E
    T5[SlaService.applyWarn/applyBreach] -->|TICKET_SLA_WARNING| E
    E --> R[查询启用规则<br/>trigger_event 匹配]
    R --> C{条件全部命中?<br/>字段/操作符白名单}
    C -- 否 --> X[跳过]
    C -- 是 --> L{automation_log<br/>唯一键幂等}
    L -- 已执行 --> X
    L -- 首次 --> A[按序执行动作<br/>ASSIGN_GROUP/ASSIGN_USER/SET_PRIORITY/<br/>SET_CATEGORY/NOTIFY/ADD_COMMENT/AUTO_ASSIGN]
    A --> LOG[写 automation_log<br/>单动作异常 success=0 不抛出]
    A -.->|动作不再派发事件| NO[防递归]
```

- `TicketService` / `SlaService` 用 `ObjectProvider<AutomationService>` 延迟解析，打断「规则引擎 → 工单服务」的循环依赖；
- `/api/automations/test` 仅做条件匹配试运行，不写日志、不执行动作。

### 9.4 智能派单选人流程

```mermaid
flowchart TB
    A[POST /api/tickets/{id}/auto-assign 或 AUTO_ASSIGN 动作] --> B[取工单 groupId]
    B --> C{处理组启用工程师}
    C -- 空 --> C2[退回全部启用工程师]
    C -- 非空 --> D[按分类技能过滤<br/>category_skill → user_skill]
    C2 --> D
    D --> E{技能匹配结果}
    E -- 空 --> E2[退回上一步候选集]
    E -- 非空 --> F[当日值班人优先<br/>oncall_schedule]
    E2 --> F
    F --> G[在途工单数升序<br/>技能等级降序<br/>id 升序]
    G --> H[复用 assign 落库 + 写操作记录 + 通知]
```

### 9.5 告警 Webhook 去重与恢复

```mermaid
sequenceDiagram
    participant M as 监控系统
    participant WC as WebhookController
    participant WS as WebhookService
    participant DB as MySQL

    M->>WC: POST /api/webhooks/alerts<br/>X-Webhook-Token + alerts[]
    WC->>WC: 校验 token（app.webhook.token），不经过 JWT
    loop 每条告警（单次最多 20 条）
        WS->>WS: alert_key = alertname|instance
        alt status = firing
            WS->>DB: 查未关闭且 alert_key 相同的工单
            alt 已存在
                WS->>DB: 追加公开评论（commented++）
            else 不存在
                WS->>DB: 建单 source=ALERT（severity → priority）并回写 alert_key（created++）
            end
        else status = resolved
            WS->>DB: 同 key 未关闭工单追加恢复评论（commented++）
        end
    end
    WC-->>M: {created, commented, skipped}
```

### 9.6 关联合并与知识沉淀

- **关联**：`ticket_relation` 双向记录（OUT/IN），`DELETE` 解除；操作类型 `LINK/UNLINK`；
- **子任务**：`parent_id` 指向父单，继承父单 `creatorId/groupId`，可选 `handlerId`；父单详情聚合 `children/childrenTotal/childrenDone`；
- **合并**：源单 `status=4` + `merge_into_id=主单`，写 `MERGE` 操作记录与公开评论；此后源单任何流转被 `assertNotMerged` 拦截（40001）；
- **知识沉淀**：工单 `POST /api/tickets/{id}/to-kb` 或问题 `toKb` 生成 `kb_document` 草稿（`review_status=0`，`source_type=TICKET/PROBLEM`），经 `kb:review` 审核通过后调用 Agent `addDocument` 写向量并置 `review_status=1/status=1`；未通过审核禁止启用与重索引。

### 9.7 服务目录动态表单校验

`service_catalog.form_schema` 为 JSON 数组，字段 `{key,label,type,required,options,placeholder}`：`key` 需匹配 `^[a-zA-Z0-9_]{1,32}$`，`type` 白名单 `text/textarea/select/radio/number/date`，字段数 ≤20。提单时 `TicketCreateRequest` 携带 `catalogId + formData`，`ServiceCatalogService.applyCatalog` 校验必填/选项/数字范围后生成标题（`目录名 - 昵称`）、追加描述字段列表，并按目录默认值补全优先级与处理组；普通提单走原有必填校验。

---

## 十、v3.3 AI 协同与知识闭环架构

### 10.1 多智能体协同（LangGraph Supervisor 模式）

入口 `route` 按规则判定：诊断/方案类关键词（排查、怎么处理、建议…）或长问题（≥30 字）进入多智能体，其余保持单 Agent 路径（省一次路由大模型调用）。

```mermaid
flowchart TD
    Q[用户问题] --> R{route 规则分流}
    R -->|简单问答/单工具| S1[retrieve 改写+多路召回+重排+阈值] --> S2[answer / agent+tools]
    R -->|诊断/方案类/长问题| SUP[supervisor 结构化路由<br/>JSON next + 最多 4 轮 + 已访问不重复]
    SUP -->|kb_agent| KB[kb_agent 知识库检索问答]
    SUP -->|ticket_agent| TK[ticket_agent 工具调用<br/>透传用户 JWT]
    SUP -->|diagnostic_agent| DG[diagnostic_agent<br/>知识库 + 相似历史工单]
    SUP -->|finish| RV[reviewer 答案校验]
    KB --> SUP
    TK --> SUP
    DG --> SUP
    RV -->|有答案且有来源/工具证据| OUT[流式输出 + 引用来源]
    RV -->|无答案/无依据/仅输出拒答| FB[通用排查建议 + 相似历史工单<br/>need_human=true + 记录 kb_gap + 转人工建单入口]
```

- **共享 State**：`AgentState` 增加 `user_token / multi / next_agent / agent_trace / visited / tool_evidence / need_human / rounds / gap_score`；
- **防循环**：`rounds < MAX_AGENT_ROUNDS(4)`，且 `visited` 中的 Agent 不再被调度；模型输出非白名单或异常时回退确定性规则路由；
- **SSE 事件**：`/chat` 在原有 `sources / token / done` 外新增 `agent` 事件（label + detail），前端实时展示「任务调度 → 诊断排查 → 答案校验」轨迹；多智能体路径的最终答案由 `reviewer` 收口后分片补发，避免多个 Agent 的 token 混杂；
- **降级**：Mock 模式使用确定性规则路由与模板答案，离线可测；`_search_kb` 在 Mock 下关闭阈值过滤。

### 10.2 检索增强与知识缺口闭环

```
问题 → expand_queries（LLM 多路改写，失败回退规则改写）
     → 每路 store.search（Qdrant dense+sparse RRF）
     → merge_hits（按 doc_name#chunk_index 去重 + RRF 融合）
     → rerank（0.6 * 词项覆盖率 + 0.4 * 归一化融合排名）
     → score >= RAG_MIN_SCORE 进入生成
     → 严格阈值无命中：_search_kb_relaxed 取 1~2 个最相近片段，标注「弱相关资料，供参考」，need_human=true
     → 仍无任何依据：_general_answer 输出通用排查思路（3~4 条步骤）+ 相似历史工单，answer_kind=general
     → reviewer 若发现模型仍输出「未找到」式拒答，同样降级为通用建议并转人工
     → /chat 流结束后异步上报 /api/tools/kb-gap（失败或 AI 异常时不报，避免脏数据）
```

- `kb_gap(id, question, score, user_id, resolved, create_time)`：后台 `GET /api/kb/gaps`（`kb:review`）查看待补充问题，`POST /api/kb/gaps/{id}/resolved`（`kb:manage`）标记已处理；
- 前端 AI 助手收到 `done.need_human=true` 时展示「转人工建单」入口，打开建单弹窗并预填问题；
- 体验兜底：不冷冰冰拒答，也不把无依据内容伪装成知识库结论——弱相关明确标注、无依据给通用排查思路并提示转人工；AI 异常返回可读提示而非空白，首条 SSE 即推 `agent` 路由事件让用户知道系统在工作；
- 设计取舍：没有在线 Cross-Encoder，重排采用可解释的轻量启发式；拒答阈值宁可保守（转人工）也不让模型硬答；检索评测集已覆盖 48 题，生成层质量尚未做 LLM 裁判评测。

### 10.3 工具用户态透传鉴权

```
前端 JWT → ChatController（取 Authorization Bearer）→ ChatService 请求体 user_token
       → Agent State.user_token → BackendTools 调 /api/tools/** 带 Authorization: Bearer <用户 JWT>
       → 后端 JWT 过滤器解析 LoginUser → ToolController 校验：
           · ticket-status：ticketService.requireVisibleTicket（报单人/处理人/主管/管理员），越权 40300
           · user-info：本人或管理员/主管，否则 40300
           · 无用户 JWT 时才回退 X-Internal-Token 系统态（全量权限，仅内部调用）
```

### 10.4 工单回流审核

- 触发：`TicketService.resolve`（1→2 待验收）事务提交后 `autoDraftKbAfterCommit`；
- 幂等：同一工单已存在 `source_type=TICKET` 且 `review_status in (0,1)` 的草稿则跳过；
- 草稿 `status=0 + review_status=0` 双重保证不被检索；`kb:review` 审核通过时调用 Agent `addDocument` 写入 Qdrant 并置为已发布；
- 同时保留已解决工单写入 `kind=ticket` 向量库（仅用于「相似工单」参考，不参与知识问答生成）。
