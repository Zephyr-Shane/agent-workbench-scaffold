# ADR-007: 记忆分层 L0-L4

- 状态：已定
- 日期：2026-12-05
- 阶段：P4/P5
- 关联：任务 P4-01/P4-02/P5-05
- 取代：无

## 背景

当前「记忆」等于把 `adk_events` 全量重放，既贵又不可控。DrawIO 场景真正需要的是「当前这张图的结构化状态」，不是语义检索。

## 决策

记忆分五层，按需实现：

| 层 | 名称 | 内容 | 存储 | 阶段 |
|---|---|---|---|---|
| L0 | 事件日志 | 原始 AgentEvent | `agent_event` | P2 |
| L1 | 工作上下文 | 本次 run 喂给模型的上下文 | 内存，按预算裁剪 | P4 |
| L2 | 会话状态 | 结构化事实（当前图、需求、待办） | `conversation.state` | P4 |
| L3 | 长期记忆 | 偏好、事实、决策 | `memory_item` + 检索 | P5 |
| L4 | 知识库 | 文档、规范、模板 | 向量库 / RAG | 后置 |

### L3 的记忆类型

- `preference`：用户偏好
- `fact`：稳定事实
- `decision`：历史决策
- `artifact_summary`：产物摘要

### L3 的生命周期

```
Turn 完成 → 抽取候选 → 去重/合并/消解冲突 → 写入 → 下轮按需检索注入
```

## 理由

- DrawIO 的核心是 L2，不是 L4。
- 分层后可以按场景逐步启用，避免过度设计。
- L0 已经由 ADR-001 提供，天然可派生 L3。

## 后果

### 正面

- 上下文可控、成本可预测。
- 场景可以只实现自己需要的层。
- 未来接向量库不影响上层。

### 负面 / 代价

- L3 的抽取质量需要评测。
- 记忆冲突消解需要策略。
- L4 后置意味着「知识库问答」暂时不支持。

## 替代方案

| 方案 | 优点 | 缺点 |
|---|---|---|
| 全量聊天记录进向量库 | 实现简单 | 噪声大、贵、不准 |
| 只做 L2 | 最省 | 跨会话无记忆 |
| 分层 L0-L4 | 可控、可演进 | 需要设计 |

## 验证方式

- `ContextBuilder` 单测：超预算按优先级裁剪。
- DrawIO 第二轮能读到 L2 的图模型，而不是整份 XML。
- L3 检索结果可解释（命中哪条记忆）。

## 落地记录（2026-12-05）

### L1 工作上下文

- `domain/platform/context/ContextBuilder`：系统指令与当前输入必需；L2 状态优先于历史；
  历史从新到旧填充；单条超长按比例截断并加 `…`；`ContextResult.sectionTokens` / `dropped` 可观测。
- `TokenEstimator.heuristic()`：CJK 1 字 ≈ 1 token，其余 4 字符 ≈ 1 token；接口可替换。
- 预算：`platform.context.max-tokens`（默认 8000，<=0 不限制）。
- ADK 适配器只注入「L2 状态块 + 本轮请求」，不重复注入历史（ADK 自己维护 session 历史）。

### L2 会话状态

- 存储：`conversation.state_json`（Flyway `V3__conversation_state.sql`）。
- 结构：`summary` / `facts` / `pendingTasks` / `artifacts` / `graph` / `lastSeq`。
- 写入路径（两条，都来自事件，保持「事件是唯一真相」）：
  1. `artifact.created`：平台补写 `version` / `size` / `nodeCount` / `edgeCount` / `summary`；
  2. `state.delta`：场景运行时上报结构化增量（DrawIO 上报图模型摘要）。
- 合并语义：`summary` 覆盖、`facts` 按 key 覆盖、`pendingTasks` 整体覆盖（空数组即清空）、
  `artifacts` 按类型覆盖、`graph` 整体覆盖；同一 seq 重放幂等。
- DrawIO 的 `graph` 只含 `id/label/shape` 与 `from/to/label`，不含 XML 与坐标。

### 验证

- `ContextBuilderTest` 6 条（裁剪优先级、截断、段落计量、渲染顺序、估算器）。
- `ConversationStateMergerTest` 6 条（覆盖/清空/幂等/未知字段）。
- `KernelIntegrationTest.artifactIsProjectedIntoConversationStateAndInjectedNextTurn`：
  第一轮产物投影进 L2，第二轮请求携带 `contextBlock`。
- `DrawioRuntimeTest.emitsCompactGraphStateDeltaForL2Memory`：`state.delta` 只带语义。
- 本地两轮对话：`state_json.graph` 4 节点 / 4 连线，`lastSeq=13`，前端历史 2 个版本正常。


## 备注

L4 的触发条件：出现「基于文档回答」的真实需求，且 L2/L3 已稳定。
