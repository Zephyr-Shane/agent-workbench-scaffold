# 从 Agent Demo 到 Agent 平台：架构演进方案

> 版本：2026-12-04
> 前置文档：`docs/reviews/2026-12-04-code-review.md`
> 配套执行计划：`docs/architecture/execution-plan.md`（任务拆解、进度跟踪、一致性机制）
> 目标：回答一个问题——**怎样让“加一个 YAML 就多一个 Agent”真正变成“加一个场景包就多一个可落地的产品能力”。**

---

## 0. 一句话诊断

当前项目把三件不同的事揉在了一起：

| 概念 | 现在由谁承担 | 问题 |
|---|---|---|
| **Agent 定义**（提示词、工作流、工具、技能） | YAML + 装配树 | ✅ 做得不错，是项目真正的资产 |
| **Agent 运行时**（一次对话怎么跑、事件怎么流） | ADK `Runner` + `AgentServiceController` | ⚠️ 直接绑死 ADK 内部模型，协议靠 Controller 硬编码 |
| **Agent 平台**（会话、记忆、资产、权限、配额、观测） | 各 Controller + 前端 localStorage | ❌ 基本没有，散落且不可复用 |

所以你现在的感受是准确的：

> “能通过 YAML 很快造一个智能体，但没有记忆、没有会话管理、没有资产管理，所有东西都要自己基于 ADK 重新实现。”

**根因不是 YAML 不够强，而是 YAML 只解决了第一层。** 平台能力从来没有被抽象成独立的一层，于是每接一个新场景，都要在 Controller 和前端页面里再手写一遍。

---

## 1. 目标形态

```
┌──────────────────────────────────────────────────────────────┐
│  接入层  Web / API / Webhook / 定时任务                        │
├──────────────────────────────────────────────────────────────┤
│  平台内核 (Platform Kernel)                                    │
│  Identity · Conversation · Turn/Run · EventLog · Artifact      │
│  Memory · Policy(权限/配额/限流) · Observability               │
├──────────────────────────────────────────────────────────────┤
│  运行时抽象 (AgentRuntime SPI)                                 │
│  run(turn) → stream<AgentEvent>   cancel(runId)                │
│  ┌────────────────┐  ┌────────────────┐  ┌────────────────┐   │
│  │ ADK Adapter    │  │ 未来: LangGraph │  │ 未来: 自研循环  │   │
│  └────────────────┘  └────────────────┘  └────────────────┘   │
├──────────────────────────────────────────────────────────────┤
│  场景包 (Scenario Pack)                                        │
│  DrawIO Pack · PPT Pack · 未来的任意 Pack                       │
│  = 定义(YAML) + 协议适配 + 产物渲染 + 校验 + 评测集             │
├──────────────────────────────────────────────────────────────┤
│  基础设施  MySQL · Blob Store · Redis · MQ · 向量库             │
└──────────────────────────────────────────────────────────────┘
```

三条原则：

1. **平台拥有事实，运行时只产生事件。** 会话、轮次、产物、记忆的权威数据在平台侧，ADK 只是“事件的生产者”。
2. **ADK 是引擎，不是地基。** 通过 SPI + 防腐层隔离，将来换引擎不改平台内核。
3. **场景包是唯一扩展点。** 新增场景 = 新增一个 pack，而不是改 Controller、改前端页面、改数据库。

---

## 2. 平台内核：先把领域模型定死

这是整个演进里最值得先做的事。模型定错，后面全是返工。

### 2.1 实体与职责

| 实体 | 说明 | 关键字段 |
|---|---|---|
| `Workspace` | 租户/团队边界，所有数据的归属根 | `id, name, ownerId, plan` |
| `AgentDefinition` | YAML 装配出来的 Agent 元数据（不是 ADK 对象） | `id, agentType, version, capabilities, configHash` |
| `Conversation` | 用户看到的一个“会话” | `id, workspaceId, agentId, title, status, lastTurnAt` |
| `Turn` | 用户的一次输入 + 系统的完整响应 | `id, conversationId, seq, userInput, status, startedAt, endedAt` |
| `Run` | 一次执行实例（一个 Turn 可能因重试/恢复有多个 Run） | `id, turnId, runtime, runtimeSessionId, status` |
| `AgentEvent` | 运行期事件日志（append-only） | `id, runId, seq, type, payload, ts` |
| `Artifact` | 产物（DrawIO XML、PPT JSON、导出文件…） | `id, conversationId, turnId, type, version, blobKey, hash, status` |
| `MemoryItem` | 长期记忆条目 | `id, scope, scopeId, kind, content, embedding, confidence` |

### 2.2 为什么必须区分这些 ID

现在项目里 `sessionId` 一个字段同时承担了：

- 前端本地会话 key
- ADK 的 session id
- 资产归属 key
- 权限判断依据

这是很多 bug 的根源（会话失效自愈、资产串号、越权）。必须拆开：

```
workspaceId      租户
conversationId   用户可见会话（平台权威）
turnId           一轮对话
runId            一次执行（可重试）
runtimeSessionId 引擎内部 id（ADK 的 sessionId，平台不暴露）
artifactId       产物
```

**前端传来的任何 ID 都只能是“请求参数”，不能是“授权依据”。** 授权一律从 token/上下文推导。

### 2.3 Turn 状态机

```
PENDING → RUNNING → (SUCCEEDED | FAILED | CANCELLED | TIMEOUT)
              ↑
          可 resume
```

有了明确状态机，才能做：

- 断线重连（前端拿 `runId` 重新订阅）
- 幂等（同一 `turnId` 重复提交不重复执行）
- 超时/取消
- 失败重试（新 `runId`，复用 `turnId`）

### 2.4 AgentEvent：平台自己的事件协议

不要让平台直接消费 ADK 的 `Event`。定义平台事件：

```json
{ "seq": 12, "type": "text.delta", "payload": { "text": "..." } }
{ "seq": 13, "type": "phase.changed", "payload": { "phase": "drawing" } }
{ "seq": 14, "type": "artifact.delta", "payload": { "node": {...} } }
{ "seq": 15, "type": "artifact.final", "payload": { "artifactId": "..." } }
{ "seq": 16, "type": "run.completed", "payload": { "usage": {...} } }
```

好处：

- 前端只认平台协议，不认 ADK
- 换引擎，前端零改动
- 事件可持久化、可回放、可审计
- 可以给事件加 `seq` 做顺序保证和断线续传

**事件日志就是会话的真相来源（event sourcing 轻量版）。** `Conversation` 的展示状态 = 事件流的投影。

---

## 3. 运行时抽象：ADK 放进去，而不是铺在下面

### 3.1 SPI 定义

```java
public interface AgentRuntime {
    RunHandle start(RunRequest request);        // 异步启动
    Flux<AgentEvent> events(String runId);      // 订阅/续订
    void cancel(String runId);
    RunStatus status(String runId);
}

public record RunRequest(
    String runId,
    String agentId,
    String runtimeSessionId,
    List<Message> context,
    Map<String, Object> inputs,
    RuntimePolicy policy            // 超时、最大事件数、工具白名单
) {}
```

### 3.2 ADK 适配层（Anti-Corruption Layer）

```
AgentRuntime (平台接口)
   └── AdkAgentRuntime
         ├── 调 ADK Runner
         ├── 把 ADK Event 翻译成平台 AgentEvent
         ├── 管理 ADK session 生命周期
         └── 吸收 ADK 版本差异
```

关键点：

- **平台内核不 import 任何 `com.google.adk.*`。** 只有 `AdkAgentRuntime` 这个包可以。
- 现在 `ChatService`、`MySQLSessionService`、`RunnerNode` 与 ADK 深度耦合，收敛到一个 adapter 模块后，升级 ADK 只改一处。
- 未来想试 LangGraph4j 或自研 ReAct 循环，新增一个 `LangGraphAgentRuntime` 即可，平台无感。

### 3.3 ADK 的能力怎么用

不要重造 ADK 已经有的东西，但要用对地方：

| ADK 能力 | 平台怎么用 |
|---|---|
| `Runner` + `Session` | 作为运行时会话，映射到 `runId`，不暴露给前端 |
| `BaseSessionService` | 保留 `MySQLSessionService`，但归到 adapter 层，作为运行时持久化 |
| `EventsCompactionConfig` | 在 adapter 里按 `RuntimePolicy` 开启，控制上下文长度 |
| `BaseMemoryService` | 不作为平台记忆的主体，只作为“检索后端”之一 |
| Workflow (Sequential/Loop/Parallel) | 保留在 YAML，继续由装配树构建 |
| MCP / Skills | 保留，但按 Agent 隔离加载 |

一句话：**ADK 负责“怎么跑”，平台负责“跑过什么、属于谁、能用来干什么”。**

---

## 4. 记忆：不要把它等同于聊天历史

这是当前最容易被低估的部分。你现在的“记忆”本质是 `adk_events` 全量重放，这既贵又不可控。

### 4.1 分层记忆模型

| 层 | 名称 | 内容 | 存储 | 生命周期 |
|---|---|---|---|---|
| **L0** | 事件日志 | 每个 turn 的原始事件 | `agent_event` 表（append-only） | 长期，可归档 |
| **L1** | 工作上下文 | 本次 run 真正喂给模型的上下文 | 内存，按 token 预算裁剪 | 单次 run |
| **L2** | 会话状态 | 结构化事实：当前图纸、已确认需求、待办 | `conversation.state` (JSON) | 会话级 |
| **L3** | 长期记忆 | 用户偏好、项目约定、历史决策 | `memory_item` + 向量检索 | 跨会话 |
| **L4** | 知识库 | 文档、规范、模板、Skill 参考 | 向量库 / RAG | 长期 |

### 4.2 关键设计

**L2 是现在最缺的。** DrawIO 场景里，“当前图的语义模型”应该是结构化 state：

```json
{
  "diagram": { "type": "sequence", "nodes": [...], "edges": [...] },
  "requirements": ["登录流程", "含异常分支"],
  "confirmed": { "layout": "left-to-right" },
  "pending": ["补充超时处理"]
}
```

这样下一轮：

- 不用把整份 XML 塞回 prompt
- Agent 能读到“结构化上下文”而不是“上一次的文本”
- 产物更新可以基于 state 做增量

**L3 要做“提取 → 巩固 → 检索”，而不是“把聊天记录全丢进去”。**

```
Turn 完成
  → 提取候选记忆（LLM 结构化抽取，带 kind/confidence）
  → 巩固（去重、合并、冲突消解、过期）
  → 写入 memory_item
下一 Turn 开始
  → 按 workspace/user/agent 检索 top-k
  → 注入 L1 上下文（带预算）
```

记忆类型建议：

- `preference`：用户偏好（“喜欢从左到右布局”）
- `fact`：稳定事实（“项目使用 Spring Boot 3”）
- `decision`：历史决策（“上次确定用泳道图”）
- `artifact_summary`：产物摘要（“v3 版本新增了异常分支”）

**L4 不要急着做。** 先有 L2 和 L3，RAG 是锦上添花。

### 4.3 上下文预算

每次 run 组装上下文时，按优先级分配 token：

```
系统提示词 / Agent 定义      (固定)
场景 Skill / 规范            (按需)
L3 检索记忆 top-k            (可配置上限)
L2 会话状态摘要              (可配置上限)
最近 N 轮对话                (滑动窗口)
当前用户输入                 (固定)
```

超预算时从低优先级开始裁。**这个预算器本身应该是平台组件，不是每个 Agent 自己写。**

---

## 5. 资产：元数据 + 内容分离

现在 `platform_asset` 把 XML 和元数据放在一张表里，`asset/list` 返回全量内容，这是不可持续的。

### 5.1 模型

```
artifact                  (元数据)
  id, workspace_id, conversation_id, turn_id,
  type (drawio|ppt|pdf|image),
  version, parent_artifact_id,
  content_hash, blob_key, size, mime,
  status (draft|valid|published), created_at

blob_store                (内容)
  本地: data/blobs/{hash前2位}/{hash}
  生产: S3 / MinIO / OSS
```

### 5.2 好处

- 列表查询只读元数据，快
- 内容按 hash 去重，同一份 XML 多版本只存一次增量（如果做 diff）
- 大文件不经过 MySQL
- 可以挂 CDN / 预签名 URL 下载
- 版本图（`parent_artifact_id`）支持“回滚到 v2”

### 5.3 产物管线

```
AgentEvent(artifact.delta)
   → 场景包校验器 (DiagramValidator / PptValidator)
   → 规范化 (排序、去重、布局)
   → 渲染 (XML / JSON / PNG / PDF)
   → 存储 (blob + metadata)
   → 发布 artifact.final 事件
```

**校验和渲染属于场景包，不属于平台内核。** 平台只负责存储、版本、权限、生命周期。

---

## 6. 场景包（Scenario Pack）：真正的“最后一公里”

这是回答你“上手一个新场景还是很难”的关键。

### 6.1 一个场景包包含什么

```
packs/drawio/
  pack.yaml                 # 元数据：id、名称、能力、依赖
  agent.yml                 # Agent 定义（复用现有 YAML 装配）
  prompts/                  # 提示词
  skills/                   # 技能
  protocol/                 # 事件协议扩展（可选）
  validator/                # 产物校验（Java/JS 插件）
  renderer/                 # 前端渲染组件
  evaluator/                # 评测集与指标
  migrations/               # 该场景需要的表/索引（可选）
```

### 6.2 场景包契约

```java
public interface ScenarioPack {
    String id();
    AgentDefinition definition();          // 从 YAML 加载
    ArtifactValidator validator();         // 校验产物
    ArtifactRenderer renderer();           // 服务端渲染（可选）
    List<EvalCase> evalCases();            // 评测集
    Map<String, Object> defaultState();    // 初始会话状态
}
```

前端通过 `pack.id()` 动态加载对应工作台组件，而不是在 `drawio/page.tsx` 和 `ppt/page.tsx` 里复制两遍。

### 6.3 新增一个场景的流程（目标）

```
1. 新建 packs/xxx/pack.yaml
2. 写 agent.yml（提示词 + 工作流 + 工具）
3. 实现 Validator（可选，默认提供通用 JSON/XML 校验）
4. 提供前端 Renderer（可选，默认 JSON 预览）
5. 跑 evaluator 基线
6. 注册到 pack registry，重启即生效
```

**不需要改 Controller、不需要改数据库、不需要动另一个场景的代码。**

这就是“YAML 造 Agent”和“场景包造产品”的区别。

---

## 7. API 方向：从“一次性流”到“可恢复的 Run”

### 7.1 现在的模式

```
POST /chat_stream  →  NDJSON 一直流到断开
```

问题：断线即丢、无法重连、无法查询历史 run、无法取消。

### 7.2 目标模式

```
POST /conversations/{id}/turns
  → 202 { turnId, runId }

GET  /runs/{runId}/events?fromSeq=0
  → SSE，支持断线重连、Last-Event-ID

POST /runs/{runId}/cancel
  → 202

GET  /conversations/{id}
  → 元数据 + 最近 N 轮摘要

GET  /conversations/{id}/turns?cursor=
  → 分页

GET  /artifacts/{id}
  → 元数据
GET  /artifacts/{id}/content
  → 内容（或 302 到预签名 URL）
```

### 7.3 前端变成“投影”

```
UI State = f(conversation metadata, turn list, run event stream)
```

- 不再自己维护 `messages` + `sessions` 双状态
- 断线重连只需 `fromSeq`
- 多标签页打开同一会话，通过 SSE 同步
- 切换会话不丢事件（事件属于 run，不属于页面）

---

## 8. 安全与治理：平台层统一做

这些不应该散落在每个 Controller：

| 能力 | 位置 | 说明 |
|---|---|---|
| 认证 | 网关 / Security Filter | JWT 或服务端 Session |
| 授权 | Kernel `PolicyService` | `can(user, action, resource)` |
| 租户隔离 | 所有查询强制 `workspace_id` | 用 MyBatis 拦截器或 Repository 基类 |
| 配额 | Kernel `QuotaService` | 按 user/workspace 限并发、限 token |
| 限流 | 网关 / Redis | 按 IP + user |
| 审计 | `AgentEvent` + `AuditLog` | 谁在什么时候对什么做了什么 |
| 密钥 | KMS / Vault | 平台托管，前端不接触明文 |
| SSRF 防护 | HTTP 客户端统一封装 | 白名单 + 私网拦截 + 禁重定向 |

**原则：安全是横切能力，不是每个接口自己记得做的事。**

---

## 9. 演进路线：先纵向做穿，再横向复制

不要一上来就抽象平台。正确顺序是：**用 DrawIO 把平台内核“逼”出来，再拿 PPT 验证抽象是否正确。**

### 阶段 A：安全止血（1-2 天）

- 轮换密钥、清 Git 历史
- 真鉴权 + 归属校验
- SSRF 白名单
- 修 XSS、日志脱敏
- 详见 code-review 文档

> 这一阶段不产生架构价值，但不做后面全是负债。

### 阶段 B：DrawIO 纵向打通（1-2 周）

目标：让 DrawIO 成为**第一个生产级场景**，同时沉淀内核。

1. 引入 `Conversation / Turn / Run / AgentEvent / Artifact` 五张核心表
2. 实现 `AgentRuntime` SPI + `AdkAgentRuntime`
3. `POST /turns` + `GET /runs/{id}/events`（可恢复 SSE）
4. 服务端 `DiagramGraph` + 确定性布局 + `DiagramValidator`
5. 模型只输出语义事件，服务端生成 XML
6. Artifact 元数据 + blob 存储 + 版本
7. 前端改用 run 事件流，删除自己拼 XML 的逻辑
8. 20 条评测集

**验收标准：** 断网重连能续、刷新页面能恢复、换模型不影响协议、产物 100% 合法。

### 阶段 C：抽内核（1 周）

从 DrawIO 的实现里提炼：

- `ConversationService` / `TurnService` / `RunService`
- `ArtifactService` / `MemoryService` / `ContextBuilder`
- `PolicyService` / `QuotaService`
- `ScenarioPack` 接口

此时再回头看哪些是 DrawIO 特有的、哪些是通用的。

### 阶段 D：PPT 迁移验证（1 周）

用 Scenario Pack 重写 PPT，**不允许修改内核代码**。

如果必须改内核，说明抽象错了，回去修。这是对架构最有效的检验。

### 阶段 E：平台化（持续）

- 配置中心 / 热更新
- 多租户 / 计费
- 可观测性 / 成本看板
- 更多场景包
- 引擎可替换验证（可选接一个非 ADK runtime）

---

## 10. 需要你拍板的几个问题

这些决定会显著影响架构，建议先想清楚：

### Q1. 产品定位是什么？

- **A. 内部平台**：只服务自己团队，优先效率，鉴权可以简化
- **B. 对外框架/开源**：优先扩展性和文档，Scenario Pack 契约要稳定
- **C. SaaS 产品**：优先多租户、配额、计费、合规

定位不同，内核复杂度差一个数量级。

### Q2. 是否要多租户？

如果未来有 B 端客户，`workspace_id` 必须从第一天就进所有表。后补极其痛苦。

### Q3. 是否坚持 ADK Java？

- 坚持：接受版本风险，把 adapter 做厚
- 不坚持：`AgentRuntime` SPI 就是逃生舱，可以先留接口，不急着换

### Q4. 记忆和资产的存储选型？

- 记忆：MySQL + 向量列（pgvector / MySQL 8.4 vector） vs 独立向量库（Qdrant/Milvus）
- 资产：本地文件 vs MinIO vs 云 OSS
- 建议：**先 MySQL + 本地/MinIO，向量能力后置**

### Q5. 优先级怎么排？

我的建议顺序：

```
安全 → DrawIO 纵向打通 → 抽内核 → PPT 验证 → 平台化
```

而不是：

```
先做通用框架 → 再套场景   ❌ 容易过度设计
先做 PPT → 再回头补 DrawIO  ❌ 两个半成品
```

---

## 11. 一句话总结

> **YAML 解决的是“Agent 怎么定义”，平台要解决的是“Agent 跑过什么、记得什么、产出什么、属于谁”。**
> 把这三层分开，ADK 退到引擎位置，DrawIO 做穿成第一个场景包，平台内核自然就长出来了。
