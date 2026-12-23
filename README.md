# AI 数字员工工单系统（v2.0 企业级）

> 面向企业 IT 运维场景的智能工单平台：**四角色 RBAC + 处理组数据隔离 + 工单全生命周期 + SLA 双保险 + RAG 数字员工 + AI 工单面板 + 统计看板**。
> 后端 Spring Boot 3.5 + MyBatis-Plus + MySQL + Redis + RocketMQ + MinIO，AI 服务 Python FastAPI + LangGraph + DeepSeek + Qdrant，前端 Vue 3 + Ant Design Vue 4 + ant-design-x-vue + ECharts，Docker Compose 一条命令启动全栈。

![工作台](docs/screenshots/02-dashboard-admin.png)

---

## 一、核心特性（v2.0）

| 能力 | 说明 |
|---|---|
| 四角色权限模型 | 系统管理员 / 服务台主管 / 工程师 / 普通员工，23 个权限点（`PermCatalog` 幂等种子），JWT 携带 `perms` 与 `deptId`，接口 `@PreAuthorize` + 数据范围 `mine/group/all/pool` 双层校验 |
| 处理组与抢单池 | 工单按处理组流转，工程师只能抢本组或未分组工单；Redis 分布式锁预占 + RocketMQ 异步落库 + 幂等兜底 |
| 工单全生命周期 | 待处理 → 处理中 → 待验收 → 已解决 → 已关闭；支持指派、转派、抢单、驳回、重开（7 天、计数）、关闭/取消、1~5 星评价 |
| 协作能力 | 公开回复 / 内部备注（仅内部可见、不通知报单人）、@提及通知、附件上传下载（MinIO）、处理时间线、操作审计 |
| SLA 双保险 | `ticket_sla_policy` 按优先级匹配；RocketMQ 延时消息分级预警/超时 + `@Scheduled` 60s 兜底扫描；待验收超 3 天自动验收；条件更新保证幂等 |
| 通知中心 | `notification` 表 + 通用 `SseHub` SSE 实时推送，断线 5s 重连，铃铛未读数与通知列表 |
| AI 产品化 | 会话持久化（`chat_session`/`chat_message`）、SSE 流式回答落库、引用来源展示、赞踩反馈；工单 AI 面板（处理建议 / 相似工单 / 摘要 / 回复草稿）；知识库管理（上传/启停/重索引/检索测试）；AI 调用日志 |
| 统计看板 | 5 个聚合接口（概览/趋势/分类/优先级/工程师负载）+ 60s 进程内缓存，写操作后主动失效；ECharts 可视化 |
| 全局搜索 | 顶栏按标题前缀搜工单 + 知识库文档名 |
| 工程化 | springdoc OpenAPI（`/swagger-ui.html`）、Actuator、单元测试、GitHub Actions CI、Docker Compose 全栈、Nginx 反向代理（SSE 关闭缓冲） |

---

## 二、技术栈

- **后端**：Java 17、Spring Boot 3.5.16、MyBatis-Plus 3.5.19、jjwt 0.12.7、Redisson 3.52.0、RocketMQ Client 5.3.4、MinIO 8.5.17、springdoc 2.8.6、Actuator
- **AI 服务**：Python 3.11、FastAPI、LangGraph、langchain-openai、Qdrant、jieba（BM25 稀疏向量）、阿里云百炼 DeepSeek + Embedding
- **前端**：Vue 3、Vite 8、TypeScript、Pinia、Vue Router、Ant Design Vue 4、ant-design-x-vue、ECharts 6、dayjs
- **中间件**：MySQL 8.0、Redis 7.4、RocketMQ 5.3.4、MinIO、Qdrant v1.20
- **测试/交付**：JUnit 5 + MockMvc + H2、pytest、JMeter、Playwright（页面走查）、GitHub Actions、Docker Compose

---

## 三、系统架构

```mermaid
flowchart LR
    U[浏览器 Vue3 + Ant Design Vue] -->|HTTP / SSE| N[Nginx 前端容器]
    N -->|/api 反向代理| B[Spring Boot 后端]
    B --> M[(MySQL 8)]
    B --> R[(Redis 7)]
    B --> MQ[[RocketMQ 5]]
    B --> O[(MinIO)]
    B -->|HTTP 内部调用| A[Python AI Agent]
    A --> Q[(Qdrant 向量库)]
    A -->|DeepSeek / Embedding| D[阿里云百炼]
    MQ -->|分类/抢单/SLA 延时消息| B
```

更完整的架构图、ER 图、状态机与核心时序图见 [`docs/architecture.md`](docs/architecture.md)。

---

## 四、快速开始（5 分钟）

### 4.1 前置条件

- Docker Desktop（建议分配 ≥ 6GB 内存，RocketMQ / MySQL / Qdrant / 后端 / Agent 同机运行）
- 可选：阿里云百炼 API Key（不填也能启动，Agent 自动进入 Mock 模式，功能可演示但回答为模板内容）

### 4.2 一条命令启动全栈

```bash
cd deploy
cp .env.example .env          # 可选：填入 DEEPSEEK_API_KEY / EMBEDDING_API_KEY
docker compose up -d --build  # 首次会构建 backend / agent / frontend 镜像并拉取中间件
docker compose ps             # 等待 ticket-backend / ticket-agent 变为 running
```

首次启动说明：

- MySQL 数据卷为空时自动执行 `deploy/init.sql`（v1 基础表）与 `deploy/migration_v2.sql`（v2 增量，幂等）；
- 后端启动时 `DataInitializer` 幂等写入处理组、角色权限点、默认 SLA 策略与 4 个演示账号，并补齐存量用户 `dept_id/enabled`；
- 后端镜像内 Maven 使用阿里云镜像（`backend/docker-maven-settings.xml`），本机实测全量构建约 2 分钟；首次 `docker compose up` 还需拉取中间件镜像；
- Nginx 已对 `/api` 关闭代理缓冲（`proxy_buffering off`），AI 对话的 SSE 流式输出可直接透传。

### 4.3 访问地址

| 服务 | 地址 |
|---|---|
| 前端 | http://localhost:8088 |
| 后端 API | http://localhost:8080 |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| 健康检查 | http://localhost:8080/actuator/health 、http://localhost:8000/health |
| MinIO 控制台 | http://localhost:9001（minioadmin / minioadmin123） |
| Qdrant 控制台 | http://localhost:6333/dashboard |

### 4.4 已有数据卷升级

若本机已运行过 v1（数据卷已存在，`init.sql` 不会重复执行），手动执行一次增量迁移：

```bash
docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < deploy/migration_v2.sql
```

### 4.5 本地开发（不使用容器跑应用）

```bash
# 1. 仅启动中间件
cd deploy && docker compose up -d mysql redis rocketmq-namesrv rocketmq-broker minio qdrant

# 2. 后端（8080）
cd backend && mvn spring-boot:run

# 3. AI Agent（8000，复制 agent/.env.example 为 .env）
cd agent && uvicorn app.main:app --host 127.0.0.1 --port 8000

# 4. 前端（5173，/api 代理到 8080）
cd frontend && npm install && npm run dev
```

> 本地跑后端时注意：`deploy/rocketmq/broker.conf` 的 `brokerIP1` 默认是 compose 服务名 `rocketmq-broker`（供容器内后端解析）。若后端在宿主机运行，需将该值改为 `127.0.0.1`，或在系统 hosts 增加一行 `127.0.0.1 rocketmq-broker`，否则 MQ 消息发送会连接失败。

---

## 五、演示账号与权限矩阵

| 账号 | 密码 | 角色 | 权限点数 | 能做什么 |
|---|---|---|---|---|
| `admin` | `admin123` | 系统管理员 | 23 | 全部功能：用户/处理组/角色权限/SLA 策略/审计日志/AI 日志/知识库/统计 |
| `supervisor` | `supervisor123` | 服务台主管 | 19 | 查看全部工单、指派/转派/解决/关闭/重开、内部备注、知识库管理、统计看板、SLA 与审计 |
| `engineer` | `engineer123` | 工程师 | 10 | 抢单池抢单、处理本组工单、提交解决、公开回复/内部备注、AI 助手与知识库查看 |
| `employee` | `employee123` | 普通员工 | 9 | 创建工单、查看自己的工单、验收通过/驳回、重开/关闭、评价、AI 助手、知识库查看 |

关键操作权限矩阵：

| 操作 | admin | supervisor | engineer | employee |
|---|---|---|---|---|
| 创建工单 | ✅ | ✅ | ✅ | ✅ |
| 查看全部 / 本组 / 仅相关 | 全部 | 全部 | 本组 | 仅相关 |
| 抢单 | ❌（非工程师） | ❌ | ✅（本组/未分组） | ❌ |
| 指派 / 转派 | ✅ | ✅ | ❌ | ❌ |
| 提交解决 | ✅ | ✅ | ✅（处理人） | ❌ |
| 验收 / 驳回 | ✅ | ✅（管理员可代办） | ❌ | ✅（报单人） |
| 关闭 / 重开 / 评价 | ✅ | ✅ | ❌ | ✅（报单人） |
| 内部备注 | ✅ | ✅ | ✅ | ❌ |
| 用户 / 角色 / SLA 管理 | ✅ | ❌ | ❌ | ❌ |
| 统计 / 审计 / AI 日志 | ✅ | 统计+审计 | ❌ | ❌ |

> 安全边界：前端按钮/菜单按权限点渲染仅用于体验，所有动作接口均由后端 `@PreAuthorize` 与数据权限校验兜底，越权返回业务码 `40300`。

---

## 六、演示路径（5 分钟）

1. **员工提单**：`employee` 登录 → 工作台「新建工单」→ 填写 VPN 故障 → 提交；AI 异步完成分类、摘要与处理组推荐（详情页可见置信度与推荐组）。
2. **工程师抢单**：`engineer` 登录 → 抢单池 → 抢单 → 工单进入处理中，报单人收到站内通知（SSE 实时推送）。
3. **协作与 AI 面板**：工程师进入详情 → 右侧点击「处理建议 / 相似工单 / 生成摘要 / 回复草稿」→ 填入回复框发送；可加内部备注（橙色标记，仅内部可见）。
4. **提交解决与验收**：工程师「提交解决」→ `employee` 登录 → 详情页「验收通过」→ 评价 5 星 → 「关闭工单」→ 需要时「重开」。
5. **主管派单**：`employee` 再提一单 → `supervisor` 在详情页「指派」给工程师，或工单中心勾选多条批量指派。
6. **管理后台**：`admin` 登录 → 管理后台查看用户/处理组/角色权限/SLA 策略/审计日志/AI 调用日志 → 可执行「重建工单向量索引」。
7. **AI 助手**：进入 AI 助手 → 新建会话 → 提问「VPN 连接成功但无法访问内网系统，怎么排查？」→ 流式回答 + 引用来源 → 赞/踩 → 刷新页面历史会话仍在。
8. **知识库**：上传运维文档 → 启停（停用即从向量库移除）→ 重索引 → 检索测试查看 Top-K 片段与得分。
9. **统计看板**：查看工单总数、SLA 达成率、AI 来源占比、趋势折线、分类饼图、工程师负载。

---

## 七、核心流程

### 7.1 工单状态机

```mermaid
stateDiagram-v2
    [*] --> 待处理: 创建工单
    待处理 --> 处理中: 指派 / 抢单
    处理中 --> 待验收: 提交解决
    待验收 --> 处理中: 驳回
    待验收 --> 已解决: 验收通过 / 超3天自动验收
    已解决 --> 已关闭: 关闭
    已解决 --> 处理中: 重开(7天内)
    已关闭 --> 处理中: 重开(7天内)
    待处理 --> 已关闭: 取消
    已解决 --> 已解决: 评价(1~5星)
    已关闭 --> 已关闭: 评价(1~5星)
```

### 7.2 抢单（高并发）

Redis 分布式锁（Redisson）预占 → 写 `grab:pending` → RocketMQ 异步消息 → 消费者用条件更新（`WHERE status=0`）落库并写 GRAB 处理记录 → 删详情缓存、推 SSE、通知报单人。重复消息按「已是本人处理中 → 幂等跳过」处理。

### 7.3 SLA 双保险

- 建单时按优先级匹配策略写 `due_time`，并发送 RocketMQ 延时消息（18 级延时 + 链式重投）；
- `@Scheduled` 每 60s 扫描兜底，防止消息丢失；
- 条件更新 `WHERE sla_status < target AND status IN (0,1,2)` 保证预警/超时只升级一次、不重复通知。

### 7.4 AI 会话流式落库

前端 `fetch` 读取 `POST /api/chat/sessions/{id}/messages` 的 SSE（`token` / `sources` / `done` / `error`）；后端 `StreamingResponseBody` 转发 Agent 流，边转发边累积答案与引用，结束后写入 `chat_message`（含 `sources_json`、`latency_ms`、`total_tokens`）并记录 `ai_invocation_log`。

---

## 八、测试与验收

| 项 | 命令 | 结果 |
|---|---|---|
| 后端单测（权限矩阵 / 全流程 / 生命周期与 SLA 幂等） | `cd backend && mvn test` | 3 个测试类全部通过 |
| Agent 离线单测（切分 / 分词 / BM25） | `cd agent && pytest -q tests` | 5 passed |
| 前端生产构建 | `cd frontend && npm run build` | 通过 |
| v2 全链路验收（57 项） | `python scripts/verify_v2.py` | 57 PASS / 0 FAIL |
| v2 并发复测 | `python scripts/loadtest_v2.py --users 200 --query 300` | 200 并发抢 1 单：仅 1 人成功、DB 仅 1 条 GRAB；300 并发列表查询 0 错误 |
| 前端页面走查（四角色 + 全业务闭环） | Playwright 脚本（见 `docs/screenshots/`） | 建单→抢单→解决→验收→评价→关闭→重开→指派→AI 对话→检索 全通过 |
| 容器化全栈（`docker compose up -d` 9 个服务） | 经 Nginx 8088 访问前端与 `/api` 代理 | 后端 health UP、Swagger 可达、`verify_v2.py` 57 PASS / 0 FAIL、抢单 MQ 落库 0.25s、Playwright 5 项 PASS / 0 控制台错误 |

压测摘要（本机单机环境，详见 [`docs/压测报告.md`](docs/压测报告.md)）：

- v1 基线：1000 并发抢同一张单，657 req/s，P99 832ms，0 超卖；1000 并发抢不同单 369 req/s，P99 1936ms；
- v2 复测（200 并发抢同一张单）：1235 req/s，P99 121ms，1 人成功，DB GRAB 记录 1 条；300 并发列表查询 743 req/s，P99 336ms，0 错误。

---

## 九、项目结构

```
ai-ticket-agent/
├─ backend/                 Spring Boot 后端（controller / service / mapper / security / grab / sla / ai / chat ...）
│  ├─ src/main/java/com/itops/ticket/
│  ├─ src/test/java/        Stage1FlowTest / PermissionMatrixTest / TicketLifecycleTest
│  ├─ src/test/resources/   H2 schema + application-test.yml
│  └─ Dockerfile
├─ agent/                   Python AI Agent（FastAPI + LangGraph + Qdrant 混合检索）
│  ├─ app/                  main / graph / vectorstore / bm25 / ingest / embedding / tools / config
│  ├─ tests/                离线单测
│  └─ Dockerfile
├─ frontend/                Vue3 + Ant Design Vue 4 + ant-design-x-vue + ECharts
│  ├─ src/{api,components,directives,layouts,router,stores,styles,utils,views}
│  ├─ nginx.conf
│  └─ Dockerfile
├─ deploy/                  docker-compose.yml / init.sql / migration_v2.sql / .env.example / rocketmq/broker.conf
├─ scripts/                 verify_v2.py / loadtest_v2.py
├─ jmeter/                  压测脚本与数据准备脚本
├─ docs/                    architecture.md / 压测报告.md / 开发偏差与决策记录.md / screenshots/
├─ .github/workflows/ci.yml GitHub Actions（backend + agent + frontend）
└─ README.md
```

---

## 十、界面截图

| 登录 | 工作台 |
|---|---|
| ![登录](docs/screenshots/01-login.png) | ![工作台](docs/screenshots/02-dashboard-admin.png) |
| 工单中心 | 工单详情（AI 面板） |
| ![工单中心](docs/screenshots/03-tickets-admin.png) | ![工单详情](docs/screenshots/15-ticket-detail-engineer.png) |
| AI 助手 | 知识库 |
| ![AI 助手](docs/screenshots/13-ai-chat.png) | ![知识库](docs/screenshots/05-knowledge-base.png) |
| 统计报表 | 管理后台（角色权限） |
| ![统计报表](docs/screenshots/06-stats.png) | ![角色权限](docs/screenshots/18-admin-roles.png) |

---

## 十一、文档索引

- [`../05_企业级升级方案.md`](../05_企业级升级方案.md)：v2 完整方案（权限模型、状态机、SLA、AI 产品化、前端方案、分期实施）
- [`../06_业务扩展方案.md`](../06_业务扩展方案.md)：v3 业务扩展方案（问题 / 变更 + 审批 / CMDB / 服务目录 / 自动化规则 / 排班 / Webhook，规划中）
- [`docs/启动说明.md`](docs/启动说明.md)：**启动专篇**——两种启动方式（Compose 全栈 / 本地开发）、9 个组件职责与端口、环境变量总表、启停运维命令、常见问题排查
- [`docs/architecture.md`](docs/architecture.md)：架构图 / ER 图 / 状态机 / 抢单与 AI 时序图（Mermaid）
- [`docs/压测报告.md`](docs/压测报告.md)：v1 基线 + v2 复测
- [`docs/开发偏差与决策记录.md`](docs/开发偏差与决策记录.md)：开发过程中的偏差、取舍与已知限制
- [`../04_简历话术与面试准备.md`](../04_简历话术与面试准备.md)：v2 简历描述、自我介绍与高频追问

---

## 十二、已知限制与说明

- **AI 依赖外部 Key**：未配置 `DEEPSEEK_API_KEY` 时 Agent 以 Mock 模式运行（分类/建议/摘要为规则模板），配置后切换真实模型；Embedding 维度需与 Qdrant collection 一致（默认 1024）。
- **单机演示环境**：RocketMQ 单 Master、MySQL 单实例、后端单实例；生产化需补集群、限流降级、密钥托管与 HTTPS。
- **SSE 连接断开日志**：浏览器关闭页面时后端可能打印 `AsyncRequestNotUsableException`/连接中止日志，属连接关闭噪音，不影响业务（抢单落库与通知已写库）。
- **批量指派**：前端对选中的待处理工单逐条调用指派接口，未做后端批量事务接口，属于 MVP 取舍。
- **个人中心**：展示资料、权限点与我的工单统计，未提供修改密码接口（v2 范围外）。
