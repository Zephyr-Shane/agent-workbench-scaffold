# Agent 记忆与上下文管理：现状与规划

> 回答「目前 Agent 的记忆、上下文如何管理？有无实现方案，还是等 P5？」。
> 结论：**已有实现，且分层设计在 P2/P3 就落进了内核**；P5 要做的是把它从 DrawIO 场景抽象成通用能力，而不是从零开始。

---

## 1. 一句话结论

| 问题 | 现状 |
|---|---|
| 短期记忆（多轮对话） | ✅ 已实现：ADK `MySQLSessionService` 落库，重启不丢；跨会话恢复由 `adk_sessions` + `adk_events` 两张表承载 |
| 工作上下文（L1） | ✅ 已实现：`ContextBuilder` 按 token 预算裁剪，`RunService.attachContext` 注入 |
| 会话状态（L2） | ✅ 已实现：`conversation.state` 由 `state.delta` 事件投影，DrawIO 把「当前图的结构化语义」写进去 |
| 长期记忆（L3/L4） | ⏸ 未做：规划在 P5 之后，依赖跨会话检索（向量库） |
| 上下文压缩 | ✅ 已接入（默认关闭）：ADK 1.14 `EventsCompactionConfig` + `LlmEventSummarizer` 滚动摘要 |
| 上下文用量可见 | ✅ 已实现：composer 显示「上下文 N%」+ hover 明细 |

---

## 2. 分层模型（L0–L4，ADR-007）

```
L0  原始事件日志    agent_event 表：唯一真相，所有状态都是它的投影
L1  工作上下文      ContextBuilder 每次 run 现拼：系统指令 + 当前输入 + L2 状态块
L2  会话状态        conversation.state：摘要 / 事实 / 待办 / 当前图语义
L3  用户长期记忆    （规划）跨会话的偏好、领域知识
L4  组织知识库      （规划）团队级共享知识，需检索
```

设计原则：**平台拥有事实，运行时只产生事件**。事件日志是唯一真相，L2 状态、metrics、产物列表都是投影，可随时重建。

---

## 3. 当前实现细节

### 3.1 短期记忆：ADK Session 持久化

- 实现类：`infrastructure/.../adapter/session/MySQLSessionService.java`
- 存储：`adk_sessions`（会话元数据 + state）、`adk_events`（每条 final 事件的 JSON）
- 开关：`adk.session-service: mysql`（`application-dev.yml`）
- 行为：
  - `appendEvent` 写穿：内存对象原地追加，final 事件异步落库（partial token 不落库）
  - 进程重启后 `getSession` 从 DB 恢复完整事件流，模型能看到全部历史
  - DB 不可用时自动退化为纯内存，对话不中断
- 注意：`handleMessageStream` 用 `runner.runAsync(userId, sessionId, ...)`，**sessionId 就是上下文边界**。这也是第五轮 bug 2 的根因——前端一旦清空 `sessionId`，下一轮就是全新会话，自然「失忆」。

### 3.2 工作上下文：ContextBuilder

- 实现类：`domain/.../platform/context/ContextBuilder.java`
- 输入：`ContextRequest`（系统指令、用户输入、L2 状态、历史轮次、maxTokens）
- 策略（按优先级）：
  1. 系统指令 + 当前输入：必需，永远保留
  2. L2 状态块：优先于历史轮次
  3. 历史轮次：从新到旧填充，放不下就丢弃更早的
  4. 单条超长文本：按字符截断，而非整条丢弃
- 预算：`platform.context.max-tokens`（默认 8000）
- 当前只注入「L2 状态块」，历史轮次由 ADK session 自己维护——**避免同一段历史被模型看到两遍**（`AdkAgentRuntime.composeInput` 的注释写明了这一点）

### 3.3 会话状态：L2 投影

- `ConversationStateService`：读写 `conversation.state_json`
- `ConversationStateMerger`：把 `state.delta` 事件增量合并进状态
- DrawIO 场景（`DrawioRuntime`）在每轮出图后发 `state.delta`，写入当前图的**结构化语义**（节点/连线，不含 XML 与坐标）
- 好处：下一轮「在刚才那张图上加一个节点」时，模型拿到的是语义而不是几万字符的 XML

### 3.4 上下文压缩：ADK EventsCompaction

- 实现位置：`RunnerNode.buildCompactionConfig`
- 机制：ADK 1.14 的 `EventsCompactionConfig` + `LlmEventSummarizer`
  - `token-threshold`：事件累积的 prompt token 超阈值时触发
  - `event-retention-size`：保留最近 N 条原文
  - `compaction-interval` / `overlap`：滑动窗口，相邻摘要间保留重叠
  - 压缩结果是一条 `compaction` 事件（`EventCompaction`），后续请求只带摘要 + 最近原文
- 配置（`application-dev.yml`，默认关闭）：

```yaml
adk:
  compaction:
    token-threshold: ${ADK_COMPACTION_TOKEN_THRESHOLD:0}   # 0 = 关闭
    retention-events: ${ADK_COMPACTION_RETENTION_EVENTS:20}
    interval: ${ADK_COMPACTION_INTERVAL:4}
    overlap: ${ADK_COMPACTION_OVERLAP:1}
```

- 为什么默认关闭：压缩要额外调用一次模型做摘要，成本/延迟需按场景评估。DrawIO 单次对话通常达不到阈值，开了也基本不触发。

### 3.5 上下文用量可见（前端）

- composer 底部徽章：「上下文 N%」+ 颜色分级（<70% 绿 / 70–90% 橙 / ≥90% 红）
- hover 明细：已用 / 窗口 / 剩余 tokens
- 数据来源优先级：
  1. 内核 `RunMetrics.promptTokens`（最近一轮真实 prompt 长度）
  2. 旧链路或 usage 缺失：按「会话字符数 / 4」估算，tooltip 标注「按字符数估算」
- 窗口大小：默认 128k（未按模型细分；后续接模型目录后可换成真实窗口）

---

## 4. 和 P5 的关系

P5（抽内核）**不是**记忆/上下文的前置条件。当前实现已经是分层、可复用的：

- `ContextBuilder` / `ConversationStateService` / `RunMetrics` 都在 `domain/platform/**`，不依赖 DrawIO
- ADK 适配在 `infrastructure/.../adapter/runtime/adk/**`，通过 `AgentRuntime` SPI 隔离

P5 要补的是**通用化**，而不是新建能力：

| 待办 | 说明 | 依赖 |
|---|---|---|
| L3 用户长期记忆 | 跨会话偏好/领域知识；需要 embedding + 检索 | 向量库选型 |
| L4 组织知识库 | 团队级共享知识，检索后拼进 L1 | 同上 + 权限模型 |
| 记忆写入门控 | 什么该记、什么不该记（去重、冲突、时效） | L3 落地后 |
| 按模型真实窗口计量 | 模型目录 + 各模型 context window | 模型配置中心 |
| 压缩策略可观测 | 压缩事件进 metrics，前端显示「已压缩 N 轮」 | 低优先级 |

---

## 5. 已知限制

1. **单会话上下文是线性的**：ADK session 保留全部 final 事件，长对话靠压缩兜底；未开压缩时理论上会撞模型窗口上限。
2. **L2 状态是「当前图」语义，不是完整对话摘要**：跨很多轮的意图漂移无法自动纠正。
3. **压缩默认关闭**：需要按场景开启并观察成本。
4. **窗口大小写死 128k**：对小于 128k 窗口的模型，占比会偏低（显示比实际更宽松）。
5. **估算回退不精确**：中文 1 字约 1–2 token，`/4` 只是英文经验值，仅用于「有个大致概念」。

---

## 6. 建议的下一步（按性价比排序）

1. **开压缩做一次长对话压测**：用 `demo-slow` 或真实模型跑 30+ 轮，确认阈值、retention、摘要质量，再决定默认值。
2. **把模型真实窗口接进前端**：模型目录里加 `contextWindow` 字段，徽章按所选模型计算占比。
3. **压缩事件可视化**：`compaction` 事件进 `RunMetrics`，前端在上下文明细里显示「已压缩 N 轮 / 保留最近 M 条」。
4. **L3 记忆先做「会话级事实」**：不引入向量库，先把每个会话的关键结论投影成结构化事实，验证「记忆有用」再上检索。
