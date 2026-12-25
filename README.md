# AI 数字员工工单系统（v3.1 企业级）

> 面向企业 IT 运维场景的智能工单平台：**四角色 RBAC + 处理组数据隔离 + 工单全生命周期 + SLA 双保险 + RAG 数字员工 + ITIL 闭环（问题 / 变更 / 审批 / CMDB / 服务目录）+ 自动化规则引擎 + 值班技能智能派单 + 关联合并 + 告警接入 + 知识审核 + CSAT**。
> 后端 Spring Boot 3.5 + MyBatis-Plus + MySQL + Redis + RocketMQ + MinIO，AI 服务 Python FastAPI + LangGraph + DeepSeek + Qdrant，前端 Vue 3 + Ant Design Vue 4 + ant-design-x-vue + ECharts，Docker Compose 一条命令启动全栈。

![工作台](docs/screenshots/02-dashboard-admin.png)

---

## 一、核心特性（v3.3）

### 1.1 工单与平台底座（v2.0）

| 能力 | 说明 |
|---|---|
| 四角色权限模型 | 系统管理员 / 服务台主管 / 工程师 / 普通员工，**45 个权限点**（`PermCatalog` 幂等种子），JWT 携带 `perms`、`deptId` 与权限版本号 `pv`，接口 `@PreAuthorize` + 数据范围 `mine/group/all/pool` 双层校验；角色权限/用户角色变更时递增版本号，旧 token 自动回源刷新权限，**权限变更实时生效、无需重新登录**，停用用户旧 token 立即失效 |
| 处理组与抢单池 | 工单按处理组流转，工程师只能抢本组或未分组工单；Redis 分布式锁预占 + RocketMQ 异步落库 + 幂等兜底 |
| 工单全生命周期 | 待处理 → 处理中 → 待验收 → 已解决 → 已关闭；支持指派、转派、抢单、驳回、重开（7 天、计数）、关闭/取消、1~5 星评价 |
| 协作能力 | 公开回复 / 内部备注（仅内部可见、不通知报单人）、@提及通知、附件上传下载（MinIO）、处理时间线、操作审计 |
| SLA 双保险 | `ticket_sla_policy` 按优先级匹配；RocketMQ 延时消息分级预警/超时 + `@Scheduled` 60s 兜底扫描；待验收超 3 天自动验收；条件更新保证幂等 |
| 通知中心 | `notification` 表 + 通用 `SseHub` SSE 实时推送，断线 5s 重连，铃铛未读数与通知列表 |
| AI 产品化 | 会话持久化、SSE 流式回答落库、引用来源展示、赞踩反馈；工单 AI 面板（处理建议 / 相似工单 / 摘要 / 回复草稿）；知识库管理；AI 调用日志 |
| 统计看板 | 概览 / 趋势 / 分类 / 优先级 / 工程师负载聚合接口 + 60s 进程内缓存，写操作后主动失效 |
| 工程化 | springdoc OpenAPI、Actuator、单元测试、GitHub Actions CI、Docker Compose 全栈、Nginx 反向代理（SSE 关闭缓冲） |

### 1.2 业务扩展（v3.0 四件套）

| 能力 | 说明 |
|---|---|
| 问题管理 | `problem` / `problem_ticket`：新建 → 分析中 → 已解决 → 已关闭；记录根因、规避措施、已知错误，关联多张工单，支持一键沉淀为知识库草稿（`sourceType=PROBLEM`） |
| 轻量审批引擎 | 模板 / 节点 / 实例 / 任务 / 留痕五表；节点串行，审批人支持 `ROLE` / `USER` / `LEADER` 三种解析方式；`ApprovalCallback` SPI（`onApproved` / `onRejected` / `onWithdrawn`）供业务方接入；条件更新防并发重复审批；节点可配审批时限（分钟）与超时动作（`REMIND` 催办 / `AUTO_APPROVE` 自动通过），`@Scheduled` 每分钟扫描 + `POST /api/approvals/scan-timeout` 手动补偿，条件更新保证只催办一次 |
| 变更管理 | 草稿 → 待审批 → 已批准 → 实施中 → 已完成（含已驳回 / 已取消）；普通 / 标准变更须绑定 ≥ 2 节点审批模板，审批结果通过回调自动流转状态；关联受影响 CI；提交时对同一 CI 的重叠窗口做冲突检测（`SELECT ... FOR UPDATE` 行锁串行 + 区间重叠判定，冲突返回 40906），提供变更日历 |
| CMDB 配置项 | `ci_item` / `ci_relation` / `ci_link`；ciType 白名单（SERVER/NETWORK/APP/DB/ENDPOINT/OTHER），关系类型 0~3；建关系 BFS 成环检测（40006）；影响分析返回下游节点、未关闭工单与在途变更；被引用配置项禁止删除（40904） |
| 服务目录 | `service_catalog` 维护动态表单（字段类型白名单 text/textarea/select/radio/number/date，≤20 字段）；前端「服务目录」卡片选择 → 动态表单提单 → 后端按 schema 校验必填/选项/数字并自动生成标题、带入默认优先级与处理组；目录项可绑定 `SERVICE_REQUEST` 审批模板：提单后自动发起审批（`approvalStatus=1`），审批中不进抢单池、不可指派/转派/关闭，通过后进入待处理，驳回自动取消工单 |

### 1.3 平台能力增强（v3.1）

| 能力 | 说明 |
|---|---|
| 自动化规则引擎 | `automation_rule` / `automation_log`；触发器 `TICKET_CREATED / TICKET_SLA_WARNING / TICKET_RESOLVED / TICKET_CLOSED`；条件字段与操作符白名单（eq/ne/in/contains/gte/lte）；动作白名单 ASSIGN_GROUP / ASSIGN_USER / SET_PRIORITY / SET_CATEGORY / NOTIFY / ADD_COMMENT / AUTO_ASSIGN；`uk_auto_log(rule_id,ticket_id,trigger_event)` 唯一键幂等；单动作异常记失败日志不阻塞主流程；动作不再派发事件防递归；支持试运行（只判条件不落日志） |
| 值班与技能路由 | `user_skill` / `oncall_schedule` / `category_skill`；智能派单按「处理组启用工程师 → 分类技能过滤 → 当日值班人优先 → 在途工单数升序 / 技能等级降序」选人；排班时间重叠校验（40905）；技能等级 1~3，覆盖式保存 |
| 工单关联合并 | `ticket_relation`（0 关联 / 1 重复 / 2 被阻塞）+ 子任务 `parent_id` + 合并 `merge_into_id`；子任务继承父单报单人与处理组，父单展示子任务进度；合并源单置为已关闭并锁定后续流转（40001），自动写操作记录与公开评论 |
| 告警 Webhook 接入 | `POST /api/webhooks/alerts`：推荐 `X-Webhook-Signature: sha256=HMAC_SHA256(secret, timestamp + "." + rawBody)` + `X-Webhook-Timestamp`（±5 分钟防重放，常量时间比较），兼容 `X-Webhook-Token`；`alert_key = alertname|instance` 去重：firing 且同键未关闭则追加评论，否则按 severity 建单（`source=ALERT`）；resolved 追加恢复评论并自动关闭对应工单；单次最多 20 条，返回 `{created, commented, skipped, closed}` |
| 知识审核 | `kb_document` 增加审核字段；手工上传默认已发布，工单/问题沉淀为待审核草稿；`GET /api/kb/drafts`、`POST /api/kb/documents/{id}/approve`（写向量后发布）、`/reject`；未审核通过禁止启用与重索引 |
| 接口限流 | `@RateLimit` 注解 + AOP 切面：Redis ZSET 滑动窗口（Lua 脚本原子执行，按 IP / 用户 / 全局维度），登录 30 次/分、注册 10 次/时、建单 30 次/分、AI 对话 20 次/分、Webhook 120 次/分；超限返回 42900；Redis 异常或关闭时降级本地固定窗口限流 |
| CSAT 与 CSV 导出 | `GET /api/stats/csat` 返回平均分、好评率、5 档分布与按处理组/工程师分组；`GET /api/stats/export/tickets` 导出 UTF-8 BOM CSV（最多 5000 行，超出 40000） |

### 1.4 AI 协同与知识闭环（v3.3）

| 能力 | 说明 |
|---|---|
| 多智能体协同 | LangGraph 双路径：简单问题保持单 Agent + 工具调用；诊断/方案类或长问题进入 Supervisor（结构化 JSON 路由，最多 4 轮、已访问 Agent 不重复），调度 `kb_agent`（知识库）/`ticket_agent`（工单/用户工具）/`diagnostic_agent`（知识库 + 相似工单排查），最后经 `reviewer` 校验：无答案或既无知识来源又无工具证据时强制降级转人工；SSE 新增 `agent` 事件展示调度轨迹 |
| 检索增强与拒答 | 查询改写（LLM 多路改写，失败回退规则改写）→ 多路召回 RRF 融合 → 轻量重排（0.6 词项覆盖率 + 0.4 归一化排名）→ 相关度阈值（`RAG_MIN_SCORE`，默认 0.3）过滤噪声；严格阈值无命中时先取弱相关片段并明确标注「供参考」，仍无依据则走体验兜底 |
| 体验兜底（不冷拒答） | ① 无命中不直接拒答：先弱相关兜底（前缀标注），再给标注清楚的通用排查思路（3~4 条可执行步骤）+ 相似历史工单 + `need_human=true` 转人工入口；② 模型拿到片段仍输出「未找到」式拒答时由 `reviewer` 统一降级为通用建议；③ AI 异常返回可读提示而非空白；④ `/chat` 首条即推送 `agent` 路由事件，Mock 模式也回放调度轨迹；⑤ 工单 AI 面板各按钮空结果有明确提示，抢单提示改为「落库处理中」并延迟刷新 |
| 知识缺口闭环 | 未命中/低置信度问题由 Agent 上报 `kb_gap` 表；`GET /api/kb/gaps` 后台列表（`kb:review`）、`POST /api/kb/gaps/{id}/resolved` 标记已处理；前端 AI 助手在兜底时给出「转人工建单」入口（预填问题），知识库页展示知识缺口 |
| 工具用户态鉴权 | Agent 调后端工具透传当前登录用户 JWT（`user_token`），后端 `/api/tools/**` 按用户角色与数据范围校验（员工只能查自己可见工单/本人信息，越权 40300）；无用户 JWT 时才回退 `X-Internal-Token` 系统态，避免 Agent 持万能 token 越权 |
| 工单回流审核 | 工单提交解决（1→2）后事务提交自动生成待审核知识草稿（`source_type=TICKET`、`review_status=0`，幂等去重）；审核通过（`kb:review`）才写入向量库进入知识问答，未审核经验不污染知识库 |
| 种子知识库 | `deploy/seed_kb/` 内置 6 篇 IT 运维 SOP（VPN/邮箱/账号/打印机/数据库/软件），`scripts/seed_kb.py` 一键幂等导入，解决全新部署知识库为空、AI 只会拒答的问题 |
| 检索评测集 | `agent/eval/qa_set.json` 48 题（36 positive + 12 negative，覆盖 6 篇 SOP）；Agent 提供 `POST /eval/retrieval` 复用线上检索链路，`scripts/eval_qa.py` 输出召回率@k / Top1 / MRR / 拒答准确率 / 综合准确率并生成 `docs/AI评测报告.md` |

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
    W[监控系统 / 告警源] -->|POST /api/webhooks/alerts| B
```

后端在 v3 新增模块包：`problem` / `approval` / `change` / `cmdb` / `catalog` / `automation` / `oncall` / `webhook`。更完整的架构图、ER 图、状态机与核心时序图见 [`docs/architecture.md`](docs/architecture.md)。

---

## 四、快速开始（5 分钟）

### 4.1 前置条件

- Docker Desktop（建议分配 ≥ 6GB 内存，RocketMQ / MySQL / Qdrant / 后端 / Agent 同机运行）
- 可选：阿里云百炼 API Key（不填也能启动，Agent 自动进入 Mock 模式，功能可演示但回答为模板内容）

### 4.2 一条命令启动全栈

```bash
cd deploy
cp .env.example .env          # 可选：填入 DEEPSEEK_API_KEY / EMBEDDING_API_KEY / WEBHOOK_TOKEN
docker compose up -d --build  # 首次会构建 backend / agent / frontend 镜像并拉取中间件
docker compose ps             # 等待 ticket-backend / ticket-agent 变为 running
```

首次启动说明：

- MySQL 数据卷为空时按 `deploy/init.sql`（v1 基础表）→ `deploy/migration_v2.sql`（v2 增量）→ `deploy/migration_v3.sql`（v3 增量）→ `deploy/migration_v4.sql`（审批超时列）→ `deploy/migration_v5.sql`（服务目录审批列）顺序初始化，均为幂等脚本；
- 后端启动时 `DataInitializer` 幂等写入处理组、45 个权限点、默认 SLA 策略、审批模板、分类技能映射与 4 个演示账号，并补齐存量用户 `dept_id/enabled`；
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

若本机已运行过 v1/v2（数据卷已存在，`init.sql` 不会重复执行），手动执行增量迁移（按版本顺序，幂等可重复执行）：

```bash
docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < deploy/migration_v2.sql
docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < deploy/migration_v3.sql
docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < deploy/migration_v4.sql
docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < deploy/migration_v5.sql
docker compose up -d --build backend frontend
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
| `admin` | `admin123` | 系统管理员 | 45 | 全部功能：用户/处理组/角色权限/SLA 策略/审计日志/AI 日志/知识库/统计 + 问题/变更/审批模板/CMDB/服务目录/自动化/排班 |
| `supervisor` | `supervisor123` | 服务台主管 | 36 | 全部工单、问题与变更管理、审批、CMDB 管理、排班与知识审核、统计导出、审计 |
| `engineer` | `engineer123` | 工程师 | 22 | 抢单、处理本组工单、问题处理、变更实施、审批中心、CMDB 查看、服务目录提单、值班查看 |
| `employee` | `employee123` | 普通员工 | 10 | 服务目录提单、查看/验收/重开/关闭自己的工单、评价、AI 助手、审批中心查看 |

关键操作权限矩阵：

| 操作 | admin | supervisor | engineer | employee |
|---|---|---|---|---|
| 创建工单 / 服务目录提单 | ✅ | ✅ | ✅ | ✅ |
| 查看全部 / 本组 / 仅相关 | 全部 | 全部 | 本组 | 仅相关 |
| 抢单 / 智能派单 | ❌ / ✅ | ❌ / ✅ | ✅ / ❌ | ❌ |
| 指派 / 转派 | ✅ | ✅ | ❌ | ❌ |
| 提交解决 | ✅ | ✅ | ✅（处理人） | ❌ |
| 验收 / 驳回 | ✅ | ✅（管理员可代办） | ❌ | ✅（报单人） |
| 关闭 / 重开 / 评价 | ✅ | ✅ | ❌ | ✅（报单人） |
| 内部备注 / 关联子任务合并 | ✅ | ✅ | ✅ | ❌ |
| 问题单 | 全部 | 全部 | 查看/新建/处理 | ❌ |
| 变更单 | 全部 | 全部（含审批） | 查看/提交/实施 | ❌ |
| 审批中心 | 全部 + 模板管理 | 待我审批/我发起 | 待我审批/我发起 | 仅我发起 |
| CMDB / 服务目录 | 管理 | 查看 + CMDB 管理 | 查看 | 查看（提单） |
| 自动化规则 / 排班技能 | 管理 | 规则查看 / 排班管理 | 排班查看 | ❌ |
| 知识审核 | ✅ | ✅ | ❌ | ❌ |
| 统计 / 审计 / AI 日志 | ✅ | 统计+审计 | ❌ | ❌ |

> 安全边界：前端按钮/菜单按权限点渲染仅用于体验，所有动作接口均由后端 `@PreAuthorize` 与数据权限校验兜底，越权返回业务码 `40300`。

---

## 六、演示路径（8 分钟）

1. **服务目录提单**：`employee` 登录 → 服务目录 → 选择「VPN 接入申请」→ 动态表单填写 → 提交；自动带入默认优先级与处理组。
2. **智能派单与自动化**：`supervisor` 进入工单详情 → 「智能派单」按技能与当日值班选人；`admin` 在「自动化规则」配置「VPN 分类自动指派网络组 + 内部备注」→ 新单创建后自动生效（执行日志可查）。
3. **工程师处理**：`engineer` 抢单池抢单 → AI 面板「处理建议 / 相似工单 / 回复草稿」→ 公开回复与内部备注 → 提交解决（自动生成待审核知识草稿）。
4. **验收与评价**：`employee` 验收通过 → 评价 5 星 → 关闭；需要时「重开」。
5. **关联 / 子任务 / 合并**：详情页右栏「关联与子任务」→ 添加关联、拆子任务（父单展示进度）、将重复单合并到主单（源单锁定）。
6. **问题管理**：`supervisor` 新建问题单 → 关联故障工单 → 填写根因与规避 → 解决 → 「沉淀为知识」生成草稿。
7. **知识审核**：`supervisor` 进入知识库 → 待审核草稿 → 通过（写入向量库后发布）或驳回。
8. **变更 + 审批**：`engineer` 提交普通变更（选择 2 级审批模板）→ `supervisor` 在审批中心审批 → 通过后变更自动变为「已批准」→ 实施中 → 完成。
9. **CMDB 影响分析**：`admin` 维护配置项与关系（成环被拦截）→ 对核心应用做影响分析，查看下游节点、未关闭工单与在途变更。
10. **AI 助手与知识闭环**：启动后先执行 `python scripts/seed_kb.py` 一键导入 6 篇种子 SOP（全新部署知识库为空时 AI 会给出通用排查建议并转人工）；`employee` 进入 AI 助手提问「VPN 连不上怎么排查？」查看调度轨迹与引用来源；再问一个知识库没有的问题 → 触发通用建议兜底与「转人工建单」；`supervisor` 在知识库页「知识缺口」看到该问题，补文档后标记已处理；最后执行 `python scripts/eval_qa.py` 跑 48 题检索评测看指标。
11. **告警接入**：`curl -X POST http://localhost:8088/api/webhooks/alerts -H "X-Webhook-Token: dev-webhook-token-change-me" -H "Content-Type: application/json" -d '{"alerts":[{"status":"firing","labels":{"alertname":"DiskFull","instance":"db-01"},"annotations":{"summary":"磁盘使用率 95%"}}]}'` → 自动建告警工单；重复告警追加评论而非重复建单。
12. **值班与排班**：`supervisor` 在「值班与技能」维护排班与工程师技能标签。
13. **统计与导出**：统计看板查看满意度分布（CSAT）→ 导出工单 CSV。

---

## 七、核心流程

### 7.1 工单状态机

```mermaid
stateDiagram-v2
    [*] --> 待处理: 创建工单
    待处理 --> 处理中: 指派 / 抢单 / 智能派单
    处理中 --> 待验收: 提交解决
    待验收 --> 处理中: 驳回
    待验收 --> 已解决: 验收通过 / 超3天自动验收
    已解决 --> 已关闭: 关闭
    已解决 --> 处理中: 重开(7天内)
    已关闭 --> 处理中: 重开(7天内)
    待处理 --> 已关闭: 取消 / 合并到主单
    已解决 --> 已解决: 评价(1~5星)
    已关闭 --> 已关闭: 评价(1~5星)
```

### 7.2 抢单（高并发）

Redis 分布式锁（Redisson）预占 → 写 `grab:pending` → RocketMQ 异步消息 → 消费者用条件更新（`WHERE status=0`）落库并写 GRAB 处理记录 → 删详情缓存、推 SSE、通知报单人。重复消息按「已是本人处理中 → 幂等跳过」处理。

### 7.3 SLA 双保险

- 建单时按优先级匹配策略写 `due_time`，并发送 RocketMQ 延时消息（18 级延时 + 链式重投）；
- `@Scheduled` 每 60s 扫描兜底，防止消息丢失；
- 条件更新 `WHERE sla_status < target AND status IN (0,1,2)` 保证预警/超时只升级一次、不重复通知；
- 升级时触发自动化事件 `TICKET_SLA_WARNING`。

### 7.4 AI 会话流式落库

前端 `fetch` 读取 `POST /api/chat/sessions/{id}/messages` 的 SSE（`token` / `sources` / `done` / `error`）；后端 `StreamingResponseBody` 转发 Agent 流，边转发边累积答案与引用，结束后写入 `chat_message` 并记录 `ai_invocation_log`。

### 7.5 审批回调与业务解耦

审批引擎只负责流转与留痕，业务侧实现 `ApprovalCallback`（`bizType` / `onApproved` / `onRejected` / `onWithdrawn`）并由 `ApprovalService` 通过 `ObjectProvider` 按序回调；变更单据此自动完成「待审批 → 已批准 / 已驳回 / 退回草稿」。任务完成用条件更新防并发，同一任务不会被重复审批。

### 7.6 自动化事件流

业务动作（建单 / SLA 预警 / 解决 / 关闭）→ `AutomationService.onEvent` 同步匹配启用规则 → 条件全部命中后按顺序执行动作 → 每个 (规则, 工单, 事件) 写一条 `automation_log`（唯一键幂等）→ 单动作异常记录 `success=0` 不向上抛；动作本身不派发新事件，避免规则互相触发递归。MQ 启用时建单事件在分类回写后触发，保证规则能匹配 AI 分类结果。

---

## 八、测试与验收

| 项 | 命令 | 结果 |
|---|---|---|
| 后端单测（权限矩阵 / 全流程与自助改密 / 生命周期与 SLA / 工具鉴权 / **V3BusinessFlowTest 11 例**） | `cd backend && mvn test` | 5 个测试类 16 例全部通过（`Stage1FlowTest` / `PermissionMatrixTest` / `TicketLifecycleTest` / `ToolAuthTest` / `V3BusinessFlowTest`） |
| Agent 离线单测（切分 / 分词 / BM25 / 检索增强 / 多智能体调度 / 工具透传 / 评测集完整性与指标口径 / 体验兜底） | `cd agent && pytest -q tests` | 22 passed |
| AI 检索评测（需真实环境 + 已导入种子知识） | `python scripts/eval_qa.py` | 输出指标并生成 `docs/AI评测报告.md`（本机未启动容器，报告待真实环境生成） |
| 前端生产构建 | `cd frontend && npm run build` | 通过 |
| v2 全链路验收（57 项） | `python scripts/verify_v2.py` | 57 PASS / 0 FAIL |
| **v3 全链路验收（82 项）** | `python scripts/verify_v3.py` | **82 PASS / 0 FAIL** |
| v2 并发复测 | `python scripts/loadtest_v2.py --users 200 --query 300` | 200 并发抢 1 单：仅 1 人成功、DB 仅 1 条 GRAB；300 并发列表查询 0 错误 |
| 前端页面走查（四角色 + v3 全页面） | Playwright 脚本（截图见 `docs/screenshots/`） | v2 闭环 + v3 九个新页面与工单详情，0 控制台错误 |
| 容器化全栈（`docker compose up -d`） | 经 Nginx 8088 访问前端与 `/api` 代理 | 后端 health UP、`verify_v2.py` 57 PASS、`verify_v3.py` 82 PASS |

`verify_v3.py` 覆盖：权限点 45 项、问题单、审批模板与变更两级审批、CMDB 成环与影响分析、服务目录动态表单、自动化规则试运行与执行日志、值班技能与智能派单、关联合并子任务、Webhook 去重与恢复、知识草稿审核、CSAT 与 CSV 导出、前端页面入口。

压测摘要（本机单机环境，详见 [`docs/压测报告.md`](docs/压测报告.md)）：

- v1 基线：1000 并发抢同一张单，657 req/s，P99 832ms，0 超卖；1000 并发抢不同单 369 req/s，P99 1936ms；
- v2 复测（200 并发抢同一张单）：1235 req/s，P99 121ms，1 人成功，DB GRAB 记录 1 条；300 并发列表查询 743 req/s，P99 336ms，0 错误。

---

## 九、项目结构

```
ai-ticket-agent/
├─ backend/                 Spring Boot 后端
│  ├─ src/main/java/com/itops/ticket/
│  │  ├─ controller/ service/ mapper/ entity/ dto/ security/ sla/ grab/ ai/ chat/ cache/
│  │  └─ problem/ approval/ change/ cmdb/ catalog/ automation/ oncall/ webhook/   ← v3 模块
│  ├─ src/test/java/        Stage1FlowTest / PermissionMatrixTest / TicketLifecycleTest / V3BusinessFlowTest
│  ├─ src/test/resources/   H2 schema + application-test.yml
│  └─ Dockerfile
├─ agent/                   Python AI Agent（FastAPI + LangGraph + Qdrant 混合检索）
│  ├─ app/                  main / graph / vectorstore / bm25 / ingest / embedding / tools / config
│  ├─ tests/                离线单测
│  └─ Dockerfile
├─ frontend/                Vue3 + Ant Design Vue 4 + ant-design-x-vue + ECharts
│  ├─ src/views/            Tickets / Problems / Changes / Approvals / Cmdb / Catalog / Automation / Oncall / KnowledgeBase / Stats ...
│  └─ Dockerfile
├─ deploy/                  docker-compose.yml / init.sql / migration_v2.sql / migration_v3.sql / migration_v4.sql / migration_v5.sql / .env.example / rocketmq/broker.conf
├─ scripts/                 verify_v2.py / verify_v3.py / loadtest_v2.py
├─ jmeter/                  压测脚本与数据准备脚本
├─ docs/                    architecture.md / 压测报告.md / 启动说明.md / 开发偏差与决策记录.md / screenshots/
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

v3.0 / v3.1 新页面：

| 问题管理 | 变更管理 |
|---|---|
| ![问题管理](docs/screenshots/25-problems.png) | ![变更管理](docs/screenshots/26-changes.png) |
| 审批中心 | CMDB 配置项 |
| ![审批中心](docs/screenshots/27-approvals.png) | ![CMDB](docs/screenshots/28-cmdb.png) |
| 服务目录 | 自动化规则 |
| ![服务目录](docs/screenshots/29-catalog.png) | ![自动化规则](docs/screenshots/30-automations.png) |
| 值班与技能 | 知识审核 |
| ![值班与技能](docs/screenshots/31-oncall.png) | ![知识审核](docs/screenshots/32-kb-review.png) |
| 统计（CSAT） | 工单详情（关联与子任务） |
| ![统计 CSAT](docs/screenshots/33-stats-csat.png) | ![工单关联](docs/screenshots/34-ticket-relations.png) |

---

## 十一、文档索引

- [`docs/design/05_企业级升级方案.md`](docs/design/05_企业级升级方案.md)：v2 完整方案（权限模型、状态机、SLA、AI 产品化、前端方案、分期实施）
- [`docs/design/06_业务扩展方案.md`](docs/design/06_业务扩展方案.md)：v3 业务扩展方案（问题 / 变更 + 审批 / CMDB / 服务目录 / 自动化规则 / 排班 / 关联合并 / Webhook / 知识审核 / CSAT，含实施状态与验收结果）
- [`docs/启动说明.md`](docs/启动说明.md)：**启动专篇**——两种启动方式、9 个组件职责与端口、环境变量总表（含 `WEBHOOK_TOKEN`）、旧数据卷升级、启停运维命令、常见问题排查
- [`docs/architecture.md`](docs/architecture.md)：架构图 / ER 图 / 状态机 / 抢单、审批回调、自动化事件流、智能派单与 Webhook 时序图
- [`docs/压测报告.md`](docs/压测报告.md)：v1 基线 + v2 复测
- [`docs/开发偏差与决策记录.md`](docs/开发偏差与决策记录.md)：开发过程中的偏差、取舍与已知限制（含 v3 决策节）
- [`docs/design/04_简历话术与面试准备.md`](docs/design/04_简历话术与面试准备.md)：v3 简历描述、自我介绍与高频追问
- [`docs/项目报告.md`](docs/项目报告.md)：**项目报告**——v3.2 增强总览、逐项实现方案、改动清单、验证数据与面试价值
- [`docs/面试准备手册.md`](docs/面试准备手册.md)：**面试准备**——项目导读路线、简历写法（可复制）、够不够找实习评估、20 组面试官问答（含 v3.3 多智能体/知识面/工具鉴权）、7 天冲刺计划与面试检查清单

---

## 十二、已知限制与说明

- **AI 依赖外部 Key**：未配置 `DEEPSEEK_API_KEY` 时 Agent 以 Mock 模式运行（分类/建议/摘要为规则模板），配置后切换真实模型；Embedding 维度需与 Qdrant collection 一致（默认 1024）。
- **Webhook 鉴权**：推荐 HMAC-SHA256 签名模式（`WEBHOOK_SECRET`），无签名头时回退共享 Token（`WEBHOOK_TOKEN`）；默认值为开发用占位串，部署时务必覆盖；未实现 IP 白名单与失败重试队列。`WEBHOOK_AUTO_CLOSE` 默认 `true`（resolved 自动关单），设为 `false` 时仅追加恢复评论。
- **旧数据卷升级**：v1/v2/v3 存量库需手动执行 `deploy/migration_v3.sql`、`deploy/migration_v4.sql`、`deploy/migration_v5.sql`、`deploy/migration_v6.sql`（幂等），否则缺少 v3 表/新列、审批超时、目录审批与知识缺口表。
- **AI 检索与多智能体**：`RAG_MIN_SCORE`（默认 0.3）控制重排相关度阈值，调高更保守（更容易转人工），调低更宽松；Mock 模式关闭阈值过滤便于离线演示。多智能体仅在诊断/方案类或长问题触发，简单问答仍走单 Agent 以控制成本；工具调用透传用户 JWT，无用户身份时回退内部 token（仅系统调用）。
- **AI 评测范围**：`scripts/eval_qa.py` 评的是检索层（召回率@k / Top1 / MRR / 拒答准确率），不评生成答案的事实一致性；报告需在真实 Embedding + Qdrant 环境运行生成，Mock 模式只验证链路可用。
- **单机演示环境**：RocketMQ 单 Master、MySQL 单实例、后端单实例；生产化需补集群、限流降级、密钥托管与 HTTPS。
- **CSAT 聚合在应用层**：为兼容 H2 测试库，满意度分组统计在 Java 侧聚合，数据量增大后应下推 SQL。
- **SSE 连接断开日志**：浏览器关闭页面时后端可能打印 `AsyncRequestNotUsableException` 等连接关闭噪音，不影响业务。
- **批量指派**：已提供后端批量接口 `POST /api/tickets/batch-assign`（单次 ≤100 条，逐条独立事务，返回成功/失败明细，部分失败不影响其他）；批量指派本身不是原子事务，属有意取舍。
- **个人中心**：展示资料、权限点与我的工单统计，未提供修改密码接口（v2 范围外）。
