# 2026-12-04 项目代码评审

> 评审对象：`agent-workbench-scaffold`（后端） + `agent-workbench-scaffold-front`（前端）
> 评审方式：静态阅读 + 编译/类型检查/lint 实测
> 结论：骨架和方向正确，但当前更接近“可运行的 Agent Demo”，还不是“可复用的 Agent 脚手架/平台”。
> 后续架构与执行：`docs/architecture/platform-evolution.md`、`docs/architecture/execution-plan.md`

---

## 0. 实测结果

| 检查 | 结果 |
|---|---|
| `mvn -q -DskipTests compile` | 通过 |
| `npx tsc --noEmit` | 通过 |
| `npm run lint` | **失败：21 errors / 30 warnings** |
| 单元测试 | `app/pom.xml` 中 `skipTests=true`，实际未执行 |

---

## 1. 项目理解

### 1.1 技术栈

- 后端：Spring Boot 3.4.3 + Google ADK 1.14.0 + Spring AI 1.1.0-M3
- 工程：DDD 六模块
  - `api`：对外 DTO / 接口
  - `trigger`：HTTP Controller
  - `domain`：Agent 装配、会话、工作流、插件
  - `infrastructure`：MyBatis DAO、MySQL SessionService
  - `app`：启动、配置、资源
  - `types`：通用枚举/异常
- 前端：Next.js 16 + React 19 + Tailwind
- 业务：DrawIO 生成、PPT 生成两个工作台

### 1.2 YAML 注册 Agent 链路

```text
application-dev.yml
  spring.config.import: agent/agent-draw-io.yml
        │
        ▼
AiAgentAutoConfigProperties  (ai.agent.config.tables)
        │
        ▼
AiAgentAutoConfig (ApplicationReadyEvent)
        │
        ▼
ArmoryService
        │
        ▼
RootNode → AiApiNode → ChatModelNode → AgentNode
        → AgentWorkflowNode → RunnerNode
        │
        ▼
按 agentId 注册 AiAgentRegisterVO Bean
```

优点：配置驱动、树形装配、按 agentId 取 Runner，确实能做到“加一个 YAML 就多一个 Agent”。

### 1.3 一次 DrawIO 对话链路

```text
Next.js /drawio
  │ POST /api/v1/chat_stream  (application/x-ndjson)
  ▼
AgentServiceController
  │ 1. 校验/重建 session
  │ 2. 订阅 ADK Runner 事件
  │ 3. 按 author 硬编码映射 phase
  │ 4. 按行解析模型输出的 JSON
  ▼
前端逐行 JSON.parse
  │ drawio_node / drawio_edge → 增量拼 XML 给 viewer
  │ drawio_done → 最终 XML + 成果卡片
  ▼
done → 后端写 platform_asset
```

### 1.4 做得好的地方

- 模块边界清晰，Agent 装配链路有设计感。
- `MySQLSessionService` 自实现 ADK `BaseSessionService`，支持重启恢复上下文，并做 DB 失败降级。
- 流式生成 + 节点/连线增量渲染 + 历史快照回看，产品体验方向正确。
- 会话失效自愈、历史版本、成果卡片等细节说明已经踩过真实问题。
- Skills 以资源目录打包、Jar 运行时解压，扩展思路不错。

---

## 2. P0：安全与权限

### 2.1 真实密钥直接提交进仓库

位置：

- `agent/agent-draw-io.yml:13-23`
- `agent/agent-ppt.yml:13-23`
- `agent/test-agent.yml:13-28`
- `docs/dev-ops/docker-compose-app.yml:18-33`
- `application-dev.yml:25-27`
- `application-prod.yml:22-24`

包含模型 API Key、百度 MCP Key、数据库密码。

建议：

1. 立即轮换所有已提交的 Key / 密码。
2. YAML 只保留 `${ENV_VAR}` 占位符，通过环境变量 / Secret 注入。
3. 用 `git filter-repo` / BFG 清理 Git 历史。
4. 加 gitleaks / trufflehog 等 pre-commit 扫描。
5. `app/pom.xml:149-157` 的 Maven `filtering=true` 会在构建期替换 `${...}`，不建议用于运行时密钥；应关闭资源过滤或改用 `@...@`。

### 2.2 后端没有真正的认证，身份由前端决定

位置：

- `login/page.tsx`
- `utils/cookie.ts:49-52`
- `drawio/page.tsx:771-781`
- `PlatformController.java:120-207, 352-432`
- `AgentServiceController.java:175-194`
- `ChatRequestDTO.java:8-19`

现状：

- 登录后前端把 `{user, userType}` 写进未签名 cookie。
- 后端所有接口从请求参数/请求体拿 `userId` 并直接信任。
- `@CrossOrigin(origins = "*")`。
- 没有 Spring Security / JWT / 服务端 Session。

影响：

- 改 cookie 即可冒充正式账号。
- 知道 `userId` 即可调用 `session/list`、`asset/list`、`session/delete`、`asset/save`，读取或删除别人的数据（IDOR）。
- 传别人的 `userId + sessionId` 可接管 ADK 会话。
- `sessionKey` 是 `Date.now()+Math.random()`（`drawio/page.tsx:163`），不能作为权限凭证。

建议：

1. Spring Security + JWT 或服务端 Session。
2. 后端从 token 解析 `userId`，删除请求体里的 `userId` 信任。
3. 所有 session/asset 查询/删除都带 `user_id` 并校验归属。
4. CORS 改白名单。
5. `sessionKey` / `assetId` 使用 `crypto.randomUUID()` 或数据库 ID。

### 2.3 自定义模型 baseUrl 存在 SSRF

位置：

- `ChatRequestDTO.java:16-19`
- `AgentServiceController.java:220-227`
- `CustomApiInterceptor.java:31-77`
- `CustomApiWebClientFilter.java:26-67`

用户可以传任意 `customBaseUrl`，后端直接请求。

建议：

1. 自定义模型地址走服务端白名单。
2. 若必须允许用户配置：只允许 https、禁止私网/回环/link-local/metadata IP、解析后校验真实 IP、禁止重定向、限制端口、统一 egress proxy。
3. `completionsPath` 固定枚举或严格校验。

### 2.4 API Key 明文落库、回传前端、写进 localStorage

位置：

- `platform.sql:47-60`
- `PlatformController.java:211-235, 322-346`
- `drawio/page.tsx:706-721`
- `ppt/page.tsx:3281`

建议：

1. 服务端加密存储（KMS / AES-GCM）。
2. `model-config/list` 只返回 `hasApiKey`，不返回明文。
3. 前端编辑留空表示“不修改”。
4. 日志统一脱敏。
5. 游客模式不持久化 Key。

### 2.5 PPT 页面存在 HTML 注入 / XSS

位置：

- `ppt/page.tsx:2043`
- `ppt/page.tsx:2153`

```tsx
dangerouslySetInnerHTML={{ __html: (el.content || '').replace(/\n/g, '<br/>') }}
```

`el.content` 来自模型输出，可被恶意 prompt 注入 HTML。

建议：

- 默认纯文本渲染 + `white-space: pre-wrap`。
- 如必须富文本，使用 DOMPurify 白名单净化。

### 2.6 静态 Map 存自定义 API 配置：内存泄漏 + 多实例失效

位置：

- `CustomApiConfigManager.java:11-28`
- `AgentServiceController.java:131, 227`
- `CustomConfigPlugin.java:27-78`

`static ConcurrentHashMap` 按 `sessionId` 存 Key，`clearConfig` 从未调用。

建议：

1. 不用全局静态 Map，放进 ADK invocation/session state 或 `CallbackContext`。
2. 用 Caffeine TTL + 最大容量，并在 done/error/cancel 清理。
3. 多实例放 Redis 或改为服务端模型配置。

---

## 3. P1：DrawIO 核心链路

### 3.1 “JSON 行 + XML”协议太脆弱

位置：

- `agent-draw-io.yml:57-84, 95-116`
- `AgentServiceController.java:291-351, 492-559`
- `drawio/page.tsx:1297-1521`

冲突点：

- 要求“不要转义双引号”，但 JSON 字符串里的双引号必须转义。
- 模型经常输出 Markdown 代码块、前后说明、空行。
- XML 过长容易截断，`drawio_done` 丢失。
- 节点/连线增量 XML 与最终完整 XML 可能不一致。
- 前端只能用 `startsWith` / `includes` 黑名单过滤 token。

建议：

- 模型只输出语义图（node / edge / done），服务端生成 XML。
- 或用 tool calling / structured output 约束 JSON Schema。
- 服务端做 XML 合法性、id 唯一、edge 端点存在、去重、大小限制校验。
- 布局用确定性算法（dagre / ELK），不要让模型算坐标。

### 3.2 最终 XML 只信 `drawio_done`

位置：

- `AgentServiceController.java:397-420, 501-505`
- `drawio/page.tsx:1221-1233`

后端只在收到 `drawio_done` 且 phase 为 `drawing/done` 时落库。模型没输出、截断或来自 reviewer 时快照为空。

建议：

- 服务端维护 `DiagramGraph`，node/edge 事件驱动更新。
- `done` 时由服务端生成最终 XML 并落库。
- 前端不再自己拼最终 XML。

### 3.3 阶段映射硬编码，Reviewer 和新 Agent 无法接入

位置：

- `AgentServiceController.java:239-256, 501-505`
- `agent-draw-io.yml:87-117, 138-144`
- `drawio/page.tsx:1364`

问题：

- Controller 写死 `agent_analyst/agent_drawer/agent_reviewer`。
- YAML 定义了 reviewer，但 sequential 工作流没挂它。
- 即使挂了，`reviewing` 阶段的 `drawio_done` 也不会被当作最终稿。
- 新增 Agent 必须改 Controller。

建议：

- YAML 声明 `role` / `phase` / `artifactPolicy`。
- 或改为显式 `artifact.final` 事件，前端按事件渲染，不按 agent 名推断。

### 3.4 流式实现存在阻塞和资源风险

位置：

- `AgentServiceController.java:178-183, 514-517, 356-385`

问题：

- `Thread.sleep(250)` 阻塞 reactive 回调线程。
- `ResponseBodyEmitter` 5 分钟超时。
- NDJSON 无心跳，经 Nginx 可能被缓冲。
- 大量 `catch (Exception ignored) {}`。
- abort 后底层 LLM 未必取消。
- 无背压。

建议：

1. 去掉服务端 sleep，动画放前端；需要节奏用 `delay`。
2. 标准 SSE + heartbeat + `X-Accel-Buffering: no`。
3. 每 turn 超时、最大 token、最大事件数。
4. 错误结构化，不静默吞。
5. 取消时取消上游并记录事件。
6. 连接断后停止消费。

### 3.5 DrawIO Agent 加载了全部 Skills

位置：

- `agent-draw-io.yml:25-27`
- `DefaultToolSkillsCreateService.java:42-87`

`path: agent/skills` 会把 drawio、ppt、pdf、battle-plan 全部加载。

建议：

- 按 Agent 拆分目录，例如 `agent/skills/drawio/`。
- 或增加 include/exclude 白名单。
- Skills 按需加载，避免上下文污染。

### 3.6 缺少 DrawIO 质量校验与评测

建议：

1. `DiagramValidator`：XML 可解析、id 唯一、edge 端点存在、节点不重叠、边界内。
2. 确定性布局：dagre / ELK / 固定泳道 / 分层布局。
3. 评测集：20-50 个典型 prompt，指标包括 XML 合法率、渲染成功率、重叠率、耗时、token 成本。
4. Reviewer 只做一次修正，避免成本和延迟失控。

### 3.7 携带画布上下文会重发整份 XML

位置：`drawio/page.tsx:1673-1675`

建议：

- 服务端保存图模型，下一轮通过 session state 提供。
- 或只传摘要/变更部分。
- 启用 ADK `EventsCompactionConfig`。

---

## 4. P1：YAML 装配与后端架构

### 4.1 YAML 装配缺少校验

位置：

- `AiAgentAutoConfig.java:26-34`
- `AiAgentAutoConfigProperties.java:13-16`
- `DefaultArmoryFactory.java:84-98`
- `SequentialAgentNode.java:32-33`
- `AbstractArmorySupport.java:45-51`

问题：

- `enabled` 定义但未使用。
- `sub-agents` 写错名字会被静默丢弃。
- 重复 `agentId` 覆盖已有 Bean。
- 任一 Agent 装配失败，整个应用启动失败。
- 无配置 schema。
- 无 `agentType` / `capabilities` 元数据。

建议：

1. 启动时校验：agentId 唯一、appName 唯一、subAgents 存在、runner.agentName 存在、type 合法、MCP/skills 路径存在。
2. 错误信息包含表名、agent 名、缺失项。
3. 单 Agent 失败不影响其他 Agent，并暴露健康状态。
4. 增加 `agentType` / `capabilities`，前端按类型过滤。
5. 提供 JSON Schema / 配置元数据。
6. 增加 dev 配置重载。
7. 删除无用的 `enabled` 或真正实现它。

### 4.2 配置矩阵不一致

- `application-dev.yml:18-23` 只 import drawio。
- `application-prod.yml:16-20` import drawio + ppt。
- `application-test.yml:16-40` 无 datasource、无 agent import。
- `docker-compose-app.yml:26-33` 又配置 PPTAGENT 环境变量。

建议：

- 统一 profile 配置。
- test 使用 Testcontainers MySQL 或 H2 + 完整 schema。
- Docker 不堆环境变量，改挂载配置文件或配置中心。
- CI 校验各 profile 能加载。

### 4.3 Controller 上帝类 + 分层倒置

- `AgentServiceController.java` 561 行：HTTP、session 自愈、phase 映射、JSON 解析、协议适配、设计思路、资产落库、直接依赖 `IPlatformAssetDao`。
- `PlatformController.java` 434 行：登录、会话、模型配置、资产四类事情。
- `trigger` 直接依赖 `infrastructure` DAO，违反 DDD 分层。

建议：

- 拆分 `AuthController` / `SessionController` / `ModelConfigController` / `AssetController` / `AgentStreamController`。
- 抽 `AgentEventAdapter` / `DrawioChunkAdapter` / `PptChunkAdapter`。
- 抽 domain service：`ConversationArtifactService`。
- `@RestControllerAdvice` 统一异常。
- Controller 只做参数校验 + 调 domain。

### 4.4 未知 agentId 返回 500

`DefaultArmoryFactory.getAiAgentRegisterVO` 直接 `getBean`，未知 id 抛 `NoSuchBeanDefinitionException`；`ChatService` 的 null 检查永远不会命中。

建议：捕获后抛 `AppException`。

### 4.5 依赖矩阵脆弱

`pom.xml:49-65` 中已有 ADK 1.14 / MCP 0.14 / Jackson 2.21 / Spring AI 1.1.0-M3 的强制覆盖说明。

建议：

- 记录覆盖原因和升级步骤。
- 加最小启动 + 一次 chat 的 smoke test。
- Dependabot/Renovate 管理，但 ADK/Spring AI/MCP 一起验证。
- 长期回到官方 BOM 对齐的稳定版本。

---

## 5. P2：数据、持久化与性能

### 5.1 会话列表和资产历史一次返回全量内容

- `PlatformController.java:120-131`：`session/list` 返回每个会话的 `messages_json`。
- `PlatformController.java:395-432`：`asset/list` 返回最多 50 条完整 XML/JSON。
- `platform.ts:144-155`。

建议：

- `session/list` 只返回元数据。
- 新增 `session/get` 按需拉消息。
- `asset/list` 只返回元数据，新增 `asset/get?id=`。
- 分页 + cursor。
- 历史版本懒加载。

### 5.2 前端每次 token 更新都可能重写 localStorage

- `drawio/page.tsx:549-558`
- `drawio/page.tsx:560-578`
- `drawio/page.tsx:1149-1179`
- `drawio/page.tsx:936-957`

问题：

- `messages` 每 120ms 变一次 → `setSessions` → localStorage 全量序列化。
- localStorage 5MB 上限易打满，失败只 `console.error`。
- `messages_json` 也全量重写。

建议：

1. 单一数据源：sessions 存元数据，当前消息单独存。
2. 只在 done/error/cancel 提交一次。
3. localStorage 防抖或改 IndexedDB。
4. 裁剪 steps/token，大 XML 只存 assetId。
5. quota 错误提示用户。

### 5.3 `platform_asset` 上限和删除只按 `session_key`

- `IPlatformAssetDao.java:24-34`
- `AgentServiceController.java:400-402`
- `PlatformController.java:363-366`

建议：

- 所有查询/删除统一 `(user_id, session_key)`。
- 增加 `turn_id` / `content_hash` 幂等。
- 删除和插入用事务。

### 5.4 删除会话没有清理 ADK 会话和事件

`PlatformController.sessionDelete` 只删 `platform_session` 和 `platform_asset`，没删 `adk_sessions/adk_events` 和 `CustomApiConfigManager`。

建议：

- 通过 domain service 统一删除。
- 定时清理无主 asset、过期 ADK 事件、空会话。
- 事务或补偿。

### 5.5 `MySQLSessionService` 内存缓存无上限，事件同步落库

- `MySQLSessionService.java:48-49, 214-242`

建议：

1. Caffeine：maximumSize + expireAfterAccess。
2. 事件异步批量落库，注意顺序和重试。
3. `session_id + event_id` 幂等。
4. 启用 `EventsCompactionConfig`。
5. 多实例加行级锁/乐观锁。

### 5.6 缺少配额、限流、输入大小限制和成本统计

建议：

- Bucket4j / Redis 限流。
- `ChatRequestDTO` 加 `@Size`。
- 限制单轮时长、节点数、XML 大小。
- 采集 token usage，按 user/session/agent 落库。
- 成本看板：耗时、token、失败率。

### 5.7 没有数据库迁移机制

建议：引入 Flyway/Liquibase，按版本管理 schema，统一本地/test/prod。

---

## 6. P2：前端工程

### 6.1 两个 3000+ 行单文件组件

- `drawio/page.tsx`：3023 行
- `ppt/page.tsx`：3345 行

建议拆分为 hooks + 组件：

```text
features/workspace/
  useWorkspaceSessions.ts
  useChatStream.ts
  useArtifactHistory.ts
  useModelConfig.ts
  ChatPanel.tsx
  SessionSidebar.tsx
  ArtifactHistory.tsx
  DrawioCanvas.tsx
  PptCanvas.tsx
```

共享 `StreamEvent` / chunk 类型，避免前后端协议漂移。

### 6.2 lint 当前是红的

`npm run lint`：21 errors / 30 warnings。

典型：

- `api/agent.ts:79,226,237`：`any`
- `page.tsx:98`：render 期间调用 `Date.now()`
- `ppt/page.tsx`：大量 `any`、`prefer-const`、未使用变量
- `drawio/page.tsx`：未使用类型、未使用变量、无效 eslint-disable

建议：先 `--fix`，再补类型，CI 加 lint gate。

### 6.3 `sessions` 和 `messages` 双状态源，流式中切换会话有竞态

建议：

- 每 turn 生成 `turnId`，事件带 `turnId`。
- 前端只接受当前 turn 的事件。
- `messages` 用 reducer。
- 切会话时取消/隔离当前 turn。
- abort 只走一个收尾路径。

### 6.4 依赖外部 CDN 的 DrawIO viewer / editor

- `DrawioViewer.tsx:25-28`
- `react-drawio` 默认依赖 `embed.diagrams.net`
- `TODO.md` A 已记录

建议：

- 静态资源放 `public/drawio/` 或自托管。
- 环境变量指向内网。
- 加 CSP。
- 提供无外网降级路径。

### 6.5 登录态与用户数据隔离只是前端约定

建议：服务端真正鉴权；敏感配置不进 localStorage；退出清理 owner 缓存。

---

## 7. P2：测试、文档与可观测性

### 7.1 测试实际被跳过

`app/pom.xml:167-179`：

```xml
<skipTests>true</skipTests>
```

现有测试多为依赖真实模型/网络的联调测试。

建议：

- 单元测试：协议解析、图校验、session merge、权限。
- 集成测试：Testcontainers MySQL + mock LLM。
- 前端 Playwright：登录 → 建会话 → 发消息 → 渲染 → 历史回看。
- 重点补：截断/代码块/多行 JSON/非法 XML、重叠/悬空边、越权、SSRF。

### 7.2 没有 CI / 质量门禁

建议 CI：

```yaml
- mvn -q -DskipTests compile
- mvn test
- npm ci
- npx tsc --noEmit
- npm run lint
- npm run build
- gitleaks detect
```

### 7.3 README 还是脚手架模板

`README.md:1-10` 仍是 `xfg-frame-archetype` 的 DDD 教程链接。

建议补：

1. 项目是什么
2. 5 分钟快速启动
3. YAML 字段说明 + 示例
4. 如何新增 Agent
5. DrawIO 流式协议
6. 部署（Docker/Nginx/SSE）
7. 常见问题

### 7.4 可观测性不足

建议：

- Micrometer + Actuator。
- 每 turn 记录 `turnId/userId/sessionId/agentId/phase/duration/tokenIn/tokenOut/artifactValid/errorCode`。
- 日志脱敏，禁止打印完整 prompt 和 Key。
- 前端诊断面板。

---

## 8. 建议落地顺序

### 第 0 阶段：安全止血（1-2 天）

1. 轮换所有泄露密钥，清理 Git 历史。
2. Spring Security + JWT/Session。
3. 所有接口从 token 取 userId，删除客户端 userId 信任。
4. 所有 session/asset 查询加归属校验。
5. SSRF 白名单 / 私网拦截。
6. 修 PPT XSS。
7. 日志脱敏。

### 第 1 阶段：DrawIO 核心重构（3-5 天）

1. 版本化流式协议（turnId/seq/artifact/final）。
2. 服务端 `DiagramGraph` + 最终 XML 生成。
3. `DiagramValidator`。
4. 去 `Thread.sleep`，SSE + heartbeat。
5. 修 Reviewer / phase 硬编码。
6. Skills 按 Agent 拆分。
7. 20 条 DrawIO 评测集。

### 第 2 阶段：脚手架能力补全（1 周）

1. YAML schema + 启动校验 + 清晰错误。
2. `agentType` / `capabilities` 元数据。
3. 配置矩阵统一，test profile 可启动。
4. 拆 Controller，流式适配器独立。
5. 统一异常和错误码。

### 第 3 阶段：性能与工程质量（1-2 周）

1. 会话/资产 metadata/content 拆分 + 分页。
2. 前端拆 3000 行页面，消除双状态源。
3. 修 lint，补单测 + E2E + CI。
4. localStorage 改 IndexedDB / 降低写入频率。
5. Flyway。
6. token/成本/延迟监控。
7. 自托管 drawio。

---

## 9. 如果只做三件事

1. **安全**：轮换密钥 + 真鉴权 + 归属校验 + SSRF 白名单。
2. **DrawIO 服务端权威图模型**：模型只出语义节点/连线，服务端校验、布局、生成 XML、落库。
3. **拆 Controller + 拆前端页面 + 补测试**。

---

## 10. 一句话总结

> 当前项目的价值在“Agent 装配骨架”，但会话、记忆、资产、协议、UI、评测这些“让场景真正可用”的部分还停留在 Demo 级；先补平台内核，再谈通用脚手架。
