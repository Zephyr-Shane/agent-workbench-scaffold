# Google ADK 记忆管理与本项目持久化方案调研笔记

> 调研基线：ADK Java **1.14.0**（2026-11-02 发布），源码实证自本地 `google-adk-1.14.0-sources.jar`；
> 项目已从 0.5.0 升级至 1.14.0（`pom.xml` → `google.adk.version`）。

## 1. ADK 的记忆模型（三层）

| 层 | ADK 组件 | 作用 | Java 1.14.0 实现 |
|---|---|---|---|
| 短期记忆 | `Session` + `Event` 序列 | 单次会话上下文：每轮的用户输入、模型文本、工具调用（functionCall）、工具结果（functionResponse）、stateDelta 全部以事件流形式保存 | `InMemorySessionService`（默认，JVM 内存）、`VertexAiSessionService`（GCP 云）、**本项目的 `MySQLSessionService`（自研）** |
| 会话状态 | `Session.state` + `EventActions.stateDelta` | 键值对状态，随事件增量合并（`TEMP_PREFIX` 开头的键不持久化） | 同上，随 session 存储 |
| 长期记忆 | `BaseMemoryService` | 跨会话记忆：`addSessionToMemory` 把整个会话写入记忆库，`searchMemory` 检索注入新会话 | `InMemoryMemoryService`、VertexAI RAG / Memory Bank（需 GCP） |

关键点：**Session/Event 不是黑盒**。`Session.events()` 可直接遍历完整执行历史，
每个 `Event` 暴露 `author()`（user/model/tool）、`content()`（文本与结构化 parts）、
`functionCalls()`、`functionResponses()`、`partial()`、`timestamp()` 等——这正是
「用户说了什么、调了什么工具、工具结果、模型结论」完整审计落库的数据源。

## 2. Java 版的持久化现状（本次调研核心结论）

- **官方 Java 版没有 `DatabaseSessionService`**。官方文档明确标注该服务仅 Python v0.1.0 / Go v0.1.0 支持；
  Java 只有 InMemory 与 VertexAI 两种实现。社区有 JDBC 实现 PR（google/adk-java#654、issue #700），截至 1.14.0 未合并。
- 因此本项目按官方扩展点**自研 `MySQLSessionService`**（`infrastructure/session/`）：
  - 实现 `com.google.adk.sessions.BaseSessionService` 接口的 5 个方法：
    `createSession` / `getSession` / `listSessions` / `deleteSession` / `listEvents`
  - 覆写 `appendEvent`：在默认行为（partial 跳过、stateDelta 合并、内存追加）之后把 final 事件整条 JSON 落库
  - 存储表：`adk_sessions`（会话元数据+状态）、`adk_events`（事件完整 JSON，`session_id + event_id` 唯一）
  - 序列化直接用 ADK 自带的 `JsonBaseModel.toJsonString() / fromJsonString()`——`Event`/`Session` 均继承该基类，
    content/actions/functionCall/functionResponse 结构无损保留
- 接入方式：`Runner.builder().agent(...).appName(...).sessionService(...).plugins(...).build()`
  （`InMemoryRunner` 只是 `Runner` 的便捷子类，内部写死了 InMemory 三件套）
- 开关：`application-*.yml` 中 `adk.session-service: memory | mysql`（默认 memory，向后兼容），
  由 `AdkSessionServiceFactory`（infrastructure）提供、`RunnerNode`（domain）按配置装配

## 3. 上下文压缩（Context Compaction）

- **1.14.0 已内置 events compaction 组件**（源码实证）：
  - `com.google.adk.summarizer.EventsCompactionConfig`
  - `com.google.adk.summarizer.SlidingWindowEventCompactor`（滑动窗口压缩）
  - `com.google.adk.summarizer.LlmEventSummarizer`（用 LLM 摘要替代旧事件）
  - `Runner` 构造时可选 `eventsCompactionConfig`（Builder / App 均可携带）
- 语义：当会话事件数超过配置阈值时，把窗口内旧事件压缩成摘要事件，控制上下文长度与成本
- **本项目现状**：未启用。`agent-*.yml` 的智能体 instruction 已自带上下文裁剪提示，
  且前端「携带画布上下文」是按需导出而非全量历史，暂无长度爆炸风险
- **后置演进（用户已确认搁置）**：待会话持久化稳定后，在 `Runner.builder()` 处按配置启用
  `EventsCompactionConfig`，与 `MySQLSessionService` 天然兼容（压缩结果同样作为事件落库）

## 4. 1.14.0 相对 0.5.0 的关键变化（升级依据）

与本项目直接相关：
- Spring Boot / Spring AI 集成大幅增强：ADK ↔ Spring AI **双向转换**、Spring Boot 流式聊天样例
  ——本项目自定义的 `MySpringAI`/`MyMessageConverter`（models.springai 包）直接受益于该线的修复
- 会话可恢复性：`EventActions.agentState` 检查点、暂停/恢复 invocation（`ResumabilityConfig`）
- `Event.isolationScope`、`NodeInfo.runId/parentRunId`（多智能体链路追踪更清晰）
- Gemini context cache manager（v1.12，缓存≠压缩，Gemini 专用）
- 升级实测：全模块编译一次通过、无弃用警告；行为回归点（SpringAI 包装、SSE 事件映射、工作流装配）在启动实测中覆盖

## 5. 落库数据如何支撑「追踪与审查」

`adk_events.event_json` 是 ADK `Event` 的无损序列化，一行的典型结构：
- `author`: `user`（用户输入）/ `model`（模型文本与 functionCall）/ 各智能体名（Sequential 流程中的子智能体）
- `content.parts[]`: 文本片段、`functionCall`（工具名+参数）、`functionResponse`（工具返回）
- `actions.stateDelta`: 状态变更
- `invocationId`: 同一轮对话的调用 id（把一轮内的多个事件串起来）
- `timestamp`: 精确到毫秒的时间戳
按 `session_id` 拉取即得该会话完整执行时间线；按 `invocationId` 聚合即得单轮的「输入 → 工具调用 → 工具结果 → 结论」。

## 6. 遗留与建议

- `adk_sessions` / `adk_events` 两张表需要执行（已追加到 `platform.sql`，见文末「-- 4 / -- 5」段）
- 多实例部署时 `MySQLSessionService` 天然共享会话；若出现同会话并发写，需在 DAO 层加行级锁
  （参照 Python 版 `SELECT ... FOR UPDATE` 方案，当前单机部署暂不需要）
- 长期记忆（跨会话）：1.14.0 Java 仅有 InMemory 与 GCP 两类实现；自建方案可复用 `adk_events`
  做检索（全文索引/向量库），建议与压缩一起后置规划
