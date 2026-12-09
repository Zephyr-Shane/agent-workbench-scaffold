# DrawIO → Agent 平台 执行计划

> 版本：v1.0
> 创建：2026-12-04
> 维护：每完成一个任务更新一次状态；每阶段结束做一次 Gate 检查
> 关联文档：
> - `docs/reviews/2026-12-04-code-review.md`（现状问题）
> - `docs/architecture/platform-evolution.md`（目标架构）
> - `docs/adk-memory-notes.md`（ADK 记忆调研）

---

## 0. 这份文件怎么用

这是一份**活文档**，同时承担三个角色：

1. **路线图**：从当前 Demo 到可复用框架的完整路径。
2. **设计基线**：所有已拍板的方案都在这里，避免执行到一半忘记当初为什么这么定。
3. **进度板**：每个任务有状态、有产出、有验收标准。

### 0.1 状态图例

| 标记 | 含义 |
|---|---|
| ⬜ | 未开始 |
| 🟨 | 进行中 |
| ✅ | 已完成（代码 + 测试 + 文档 + 验收） |
| ⛔ | 阻塞（需在「阻塞记录」写原因） |
| 🔁 | 返工（验收未通过） |
| ⏸️ | 暂停（主动延后，需写原因） |

### 0.2 更新规则

- **开始任务前**：把 ⬜ 改成 🟨，写下开始日期。
- **完成任务时**：确认「验收标准」全部满足，改 ✅，写完成日期。
- **发现设计要变**：先走第 6 章的「决策变更流程」，**不要先改代码**。
- **每周五**：更新第 5 章进度看板 + 写一条「本周进展 / 下周计划」。
- **每阶段结束**：执行该阶段的 Gate 检查，全部通过才能进入下一阶段。

### 0.3 任务编号

`P<阶段号>-<序号>`，例如 `P2-04`。引用时直接用编号，方便在提交信息、Issue、聊天里对齐。

---

## 1. 目标与成功标准

### 1.1 北极星

> **新增一个场景，只需要新增一个 Scenario Pack，不改平台内核、不改其他场景、不改前端主框架。**

### 1.2 分阶段成功定义

| 阶段 | 成功标志（可验证） |
|---|---|
| P1 安全 | 未登录不能读写任何数据；越权用例全部失败；仓库无明文密钥 |
| P2 内核 | 用 FakeRuntime 跑通「建会话 → 发 turn → 流事件 → 产 artifact → 断线续传」 |
| P3 DrawIO 接入 | 断网重连能续；刷新页面能恢复；服务端生成的 XML 100% 合法 |
| P4 DrawIO 生产化 | 20 条评测集跑通，指标有基线；Reviewer 生效；成本可观测 |
| P5 抽内核 | DrawIO 行为不变；内核代码中不出现 DrawIO 业务语义 |
| P6 PPT 验证 | PPT 迁移完成，内核改动为 0（或仅修抽象并回写 ADR） |
| P7 框架化 | 新人按文档 1 天内能跑通一个 hello-world 场景包 |

### 1.3 明确不做（本计划范围外）

- 计费系统、发票、支付
- 复杂 RBAC / OPA / 合规审计（只保留接口）
- 多区域部署、灾备
- 自研向量数据库
- 通用工作流 DSL（继续用 YAML 装配）
- 移动端

---

## 2. 设计基线（不可漂移）

> 这一章是「宪法」。后面所有实现与它冲突时，以这里为准；要改必须走变更流程。

### 2.1 八条不变量（Invariants）

| ID | 不变量 | 违反后果 | 守护方式 |
|---|---|---|---|
| **INV-01** | 平台内核不得依赖具体 Agent 引擎；只有 `adapter` 包可以 import `com.google.adk.*` | 换引擎即推倒重来 | ArchUnit 测试 |
| **INV-02** | 事件日志是唯一真相；会话展示状态只能由事件投影得到 | 状态不一致、无法恢复 | 代码评审 + 单测 |
| **INV-03** | 所有业务表必须带 `workspace_id`；查询条件由服务端注入 | 多租户数据串号 | MyBatis 拦截器 + 单测 |
| **INV-04** | 前端不持有权威身份；`userId/workspaceId` 一律从 token 推导 | 越权、IDOR | 集成测试 |
| **INV-05** | 产物内容与元数据分离；内容进 blob，元数据进 DB | 列表查询被大字段拖死 | Schema 评审 |
| **INV-06** | 模型输出落库前必须经过场景包 Validator；平台只信任校验后的产物 | 脏数据进库、前端崩溃 | 单测 + 评测集 |
| **INV-07** | 所有 Run 必须有界（时间 / token / 事件数），可取消、可恢复 | 跑飞、账单失控 | RuntimePolicy + 单测 |
| **INV-08** | 新增场景不得修改平台内核；只能新增 pack | 框架腐化 | Phase 6 验收 + ArchUnit |

### 2.2 决策登记表（ADR）

> 现在先登记在本文件；P0 阶段会拆成 `docs/adr/ADR-00x-*.md`。

| ADR | 决策 | 结论 | 状态 | 落地阶段 |
|---|---|---|---|---|
| **ADR-001** | 真相来源 | 事件日志为真相；`conversation/turn/run` 是投影；ADK Session 是运行时缓存 | 已定 | P2 |
| **ADR-002** | 运行时边界 | 平台内核不 import ADK；只经 `AgentRuntime` SPI + `AdkAgentRuntime` 适配 | 已定 | P3 |
| **ADR-003** | 事件协议 | 平台自定义 `AgentEvent`，ADK Event 在 adapter 内翻译，事件带 `runId + seq` | 已定 | P2/P3 |
| **ADR-004** | 资产模型 | 内容寻址 blob + 元数据表 + 版本 DAG；Artifact 类型与场景解耦 | 已定 | P2 |
| **ADR-005** | 多租户 | 共享库共享表 + `workspace_id` + `TenantContext` 自动注入 | 已定 | P1/P2 |
| **ADR-006** | 观测 | OpenTelemetry GenAI semconv；`workspaceId/conversationId/turnId/runId` 进 trace context | 已定 | P2/P4 |
| **ADR-007** | 记忆分层 | L0 事件日志 / L1 上下文 / L2 会话状态 / L3 长期记忆 / L4 知识库；先做 L2 | 已定 | P4/P5 |
| **ADR-008** | 配额 | `RunBudget(maxTokens, maxDuration, maxEvents)` 在 runtime 层强制；用户级日配额后置 | 已定 | P4 |
| **ADR-009** | 权限 | `PolicyService` 接口 + 简版 RBAC + pack 能力声明；不引入 OPA | 已定 | P1/P5 |
| **ADR-010** | 场景包 | `ScenarioPack` = 定义 + Validator + Renderer + Eval + 默认状态 | 已定 | P5/P6 |

**ADR 状态说明**：`已定` = 可以据此写代码；`提议` = 还在讨论；`废弃` = 被新 ADR 取代（保留不删）。

### 2.3 技术选型速查（防止执行时遗忘）

| 能力 | 选型结论 | 不做/后置 | 落地位置 | 阶段 |
|---|---|---|---|---|
| 会话管理 | `Conversation / Turn / Run` 三张表 + 事件日志 | 不引入 Temporal | `platform/conversation` | P2 |
| 事件流 | append-only `agent_event`，`runId + seq` 唯一 | 不把 ADK Event 当契约 | `platform/event` | P2 |
| 运行时 | `AgentRuntime` SPI + `AdkAgentRuntime` | 不换引擎 | `adapter/adk` | P3 |
| 记忆 | L0-L4 分层；先 L2 结构化状态 | L3 只建表+接口；L4 不做 | `platform/memory` | P4/P5 |
| 资产 | CAS blob + 元数据 + 版本 DAG；本地 FS → S3 | 不存 DB blob | `platform/artifact` | P2 |
| 权限 | JWT + `PolicyService` + pack capabilities | 不上 OPA/Cedar | `platform/policy` | P1/P5 |
| 配额 | `RunBudget` 运行时强制 | 用户日配额后置 | `platform/quota` | P4 |
| 观测 | OTel + GenAI semconv；本地 Phoenix/Jaeger | 不自研 trace | `platform/observability` | P2/P4 |
| 多租户 | `workspace_id` 全表 + `TenantContext` 注入 | 不做 schema-per-tenant | `platform/tenant` | P1/P2 |
| 场景包 | `ScenarioPack` + `PackRegistry` | 不做 DSL | `packs/*` | P5/P6 |

### 2.4 分层与依赖规则

```
api            ← 对外 DTO / 接口定义（不依赖任何实现）
trigger        ← HTTP / SSE / 定时任务（只依赖 domain 接口）
domain         ← 平台领域：conversation / turn / run / event / artifact / memory / policy
                 ❌ 禁止 import com.google.adk.*
infrastructure ← DAO / blob / redis / mq / otel 实现
adapter        ← AdkAgentRuntime（唯一可以 import ADK 的地方）
app            ← 启动、配置、装配
packs          ← 场景包：drawio / ppt / ...
types          ← 通用枚举、异常、常量
```

依赖方向：

```
trigger → domain ← infrastructure
              ↑
           adapter → ADK
app → 所有
packs → domain（不得反向依赖 packs）
```

**ArchUnit 规则（P0 建立）：**

1. `domain` 不得依赖 `com.google.adk..`
2. `trigger` 不得依赖 `infrastructure`
3. `domain` 不得依赖 `packs`
4. `packs` 之间不得互相依赖
5. 所有 Repository 接口在 `domain`，实现在 `infrastructure`

### 2.5 ID 与命名约定

| 对象 | 前缀 | 生成方 | 说明 |
|---|---|---|---|
| `workspaceId` | `ws_` | 服务端 | 租户边界 |
| `conversationId` | `conv_` | 服务端 | 用户可见会话 |
| `turnId` | `turn_` | 服务端 | 一轮输入+响应 |
| `runId` | `run_` | 服务端 | 一次执行，可重试 |
| `artifactId` | `art_` | 服务端 | 产物 |
| `eventSeq` | 整数 | 服务端 | 每个 run 内单调递增 |
| `runtimeSessionId` | 引擎生成 | adapter | 不暴露给前端 |

规则：

- 前端传来的 ID 只作为「请求参数」，**永远不作为授权依据**。
- 对外 API 不暴露 `runtimeSessionId`。
- 所有时间字段用 UTC 存储，展示层转换。

### 2.6 核心事件协议（草案，P2 冻结 v1）

```json
{ "runId": "run_x", "seq": 1, "type": "run.started",   "ts": "...", "payload": {} }
{ "runId": "run_x", "seq": 2, "type": "phase.changed", "ts": "...", "payload": { "phase": "drawing" } }
{ "runId": "run_x", "seq": 3, "type": "text.delta",    "ts": "...", "payload": { "text": "..." } }
{ "runId": "run_x", "seq": 4, "type": "artifact.delta","ts": "...", "payload": { "kind": "node", "data": {} } }
{ "runId": "run_x", "seq": 5, "type": "artifact.final","ts": "...", "payload": { "artifactId": "art_x" } }
{ "runId": "run_x", "seq": 6, "type": "run.completed", "ts": "...", "payload": { "usage": {} } }
{ "runId": "run_x", "seq": 7, "type": "run.failed",    "ts": "...", "payload": { "code": "...", "message": "..." } }
```

约定：

- `seq` 从 1 开始，连接内严格递增。
- 同一 `runId + seq` 幂等，可安全重放。
- 新增事件类型必须向后兼容；删除/改语义必须升 `protocolVersion`。

---

## 3. 总体路线

### 3.1 阶段图

```
P0 基线与治理 (0.5d)
   │
P1 安全止血 (2d)
   │
P2 内核最小闭环 (5d)  ←── 用 FakeRuntime 验证
   │
P3 DrawIO 接入新内核 (8d)
   │
P4 DrawIO 生产化 (4d)
   │
P4.5 入口分诊 (1d)  ←── 问答直答 / 绘图才进流水线
   │
P5 抽内核 (5d)  ←── 从 DrawIO 反推抽象
   │
P6 PPT 迁移验证 (5d)  ←── 架构验金石
   │
P7 框架化 (10d+)
```

### 3.2 关键依赖

| 任务 | 依赖 | 说明 |
|---|---|---|
| P3 DrawIO 接入 | P2 内核 | 没有 Turn/Run/Event/Artifact 就没法接 |
| P4 评测 | P3 协议稳定 | 协议变了评测要重跑 |
| P4.5 入口分诊 | P4 | 先有稳定行为基线，才能验证「绘图行为不变」 |
| P5 抽内核 | P3 + P4 + P4.5 | 图拓扑先定，`ScenarioPack` 才能是拓扑无关的 |
| P6 PPT | P5 | 验证抽象是否正确 |
| P7 框架化 | P5 + P6 | 两个场景都跑通才叫框架 |

### 3.3 时间估算假设

- 按 1 名主程 + AI 辅助，每天有效编码 4-6 小时估算。
- 不含需求变更、线上救火、等待评审。
- 总周期约 **6-8 周**（可并行部分已压缩）。

---

## 4. 阶段详解

> 每个阶段包含：目标 / 前置 / 任务表 / Gate 检查 / 风险。

---

### Phase 0：基线与治理（0.5 天）

**目标**：把「不漂移」的机制建起来，再开始写代码。

**前置**：无。

| ID | 任务 | 产出物 | 验收标准 | 关联 | 状态 |
|---|---|---|---|---|---|
| P0-01 | 建立 `docs/adr/` 目录与模板 | `docs/adr/0000-template.md` | 模板含背景/决策/后果/替代方案 | ADR-001~010 | ✅ |
| P0-02 | 将第 2 章基线固化为 ADR 文件 | `docs/adr/ADR-001..010` | 每个 ADR 一页，状态为「已定」 | 全部 | ✅ |
| P0-03 | 建立 CI 基线 | `.github/workflows/ci.yml` + `scripts/ci-local.sh` | 能跑 compile / tsc / lint / gitleaks | INV-01 | ✅ |
| P0-04 | 建立 ArchUnit 骨架 | `agent-workbench-scaffold-architecture-test` | 故意违规能被测试捕获 | INV-01/08 | ✅ |
| P0-05 | 确定分支与提交规范 | `docs/dev-ops/git-convention.md` | 提交信息带任务编号（如 `P2-04`） | - | ✅ |
| P0-06 | 建立每周回看机制 | 本文件第 5 章 | 每周五有更新记录 | - | ✅ |

**Gate 0（2026-12-05 通过）**

- [x] 10 个 ADR 文件齐全且状态明确
- [x] CI 能在本地/远端跑通（本地 `./scripts/ci-local.sh --backend-only` 已验证）
- [x] ArchUnit 能对一条故意违规的代码报错（fixture 用例通过）
- [x] 团队（你）认可第 2 章基线

**风险**：容易跳过治理直接写代码。**对策**：P0 不超过 1 天，但必须做完 P0-01/02/04。

---

### Phase 1：安全止血（2 天）

**目标**：把「不能上线」的硬伤清掉，为后续改造提供安全底座。

**前置**：P0 完成。**详细问题见** `docs/reviews/2026-12-04-code-review.md` 第 2 章。

| ID | 任务 | 产出物 | 验收标准 | 关联 | 状态 |
|---|---|---|---|---|---|
| P1-01 | 轮换所有已泄露的 Key / 数据库密码 | 轮换记录（不入库） | 旧 Key 全部失效 | - | ⏭ 本地开发暂不轮换，上线前必须执行 |
| P1-02 | 清理 Git 历史中的密钥 | 完成 DrawIO 落地后重建 Git 仓库 | 新仓库历史无密钥 | - | ⏭ 改为重建仓库（已确认） |
| P1-03 | 配置占位符化 | `agent-*.yml` 改 `${ENV}`；新增 `.local-config.yml` | 当前文件无明文密钥 | - | ✅ |
| P1-04 | 关闭 Maven 资源过滤对密钥的构建期替换 | `app/pom.xml` filtering=false | 应用本地启动成功 | - | ✅ |
| P1-05 | 引入 Spring Security + JWT | `SecurityConfig`、`JwtService`、HttpOnly Cookie | 无 token 401；登录 Set-Cookie 验证通过 | INV-04 | ✅ |
| P1-06 | 移除客户端 `userId` 信任 | 控制器统一从 `AuthContext` 取身份 | 请求体伪造 userId 被忽略 | INV-04 | ✅ |
| P1-07 | session / asset 归属校验 | 查询/删除/资产全部按 token userId 过滤 | 跨用户读/删/资产查询均被拒 | INV-03 | ✅ |
| P1-08 | SSRF 防护 | `SafeUrlValidator` + 两个请求入口接入 | 私网/回环/metadata 地址被拒；11 条单测通过 | - | ✅ |
| P1-09 | 修复 PPT XSS | `ppt/page.tsx` 改纯文本渲染 | 注入 `<img onerror>` 不执行；`tsc` 通过 | - | ✅ |
| P1-10 | 日志脱敏 | `LogMasker` + Logback `%maskedMsg` | 日志中无 Key/Authorization | - | ✅ |
| P1-11 | 移除静态 `CustomApiConfigManager` | `CustomApiConfig` 写入 ADK session state | 静态 Map 已删除 | - | ✅ |
| P1-12 | CORS 白名单 | `SecurityConfig` 显式白名单 + credentials | 预检仅回显 `http://localhost:3000` | - | ✅ |
| P1-13 | 安全回归用例 | SSRF 15 条 + JWT 6 条 + 归属 5 条 + XSS 守卫 | 单测全绿；curl 越权验证通过 | INV-04 | ✅ |

**Gate 1**

- [x] 未登录访问任何业务接口返回 401（curl 验证）
- [x] 用户 A 无法读/删用户 B 的会话与资产（双账号 curl + 5 条归属单测）
- [x] 自定义 baseUrl 无法访问 `127.0.0.1`、`10.x`、`169.254.169.254`（15 条单测）
- [ ] 仓库 + Git 历史无明文密钥：**当前文件已无明文**；历史待 P1-02 重建仓库后清除
- [x] 日志无 Key 片段（Logback `%maskedMsg` + `LogMasker`）
- [x] PPT 注入用例不执行脚本（`dangerouslySetInnerHTML` 已清零，CI 增加守卫）

> P1-01（轮换密钥）与 P1-02（清历史）按决策延期：本地测试阶段不轮换；完成 DrawIO 落地后重建 Git 仓库再统一处理。

**风险**：改鉴权会牵动所有前端请求。**对策**：先加 token 但保留旧接口兼容一周，再删旧路径。

---

### Phase 2：内核最小闭环（5 天）

**目标**：不接真实 Agent，先用 FakeRuntime 把「会话 → 轮次 → 运行 → 事件 → 产物 → 续传」跑通。

**前置**：P1 完成。

#### 2.1 数据模型（P2-01）

新增表（与旧表并存，不删旧表）：

| 表 | 关键字段 | 说明 |
|---|---|---|
| `workspace` | `id, name, owner_id, plan, created_at` | 租户 |
| `agent_definition` | `id, workspace_id, agent_type, version, config_hash, config_json, status` | YAML 装配后的元数据 |
| `conversation` | `id, workspace_id, agent_id, title, status, last_turn_at` | 会话 |
| `turn` | `id, conversation_id, seq, user_input, status, started_at, ended_at` | 轮次 |
| `run` | `id, turn_id, runtime, runtime_session_id, status, error_code, started_at, ended_at` | 执行 |
| `agent_event` | `id, run_id, seq, type, payload_json, created_at`，唯一键 `(run_id, seq)` | 事件日志 |
| `artifact` | `id, conversation_id, turn_id, type, version, parent_artifact_id, content_hash, blob_key, size, status` | 产物元数据 |
| `memory_item` | `id, workspace_id, scope, scope_id, kind, content, confidence, embedding, expires_at` | 长期记忆（先建表） |
| `quota_usage` | `id, workspace_id, user_id, period, tokens, runs, cost` | 配额（先建表） |
| `audit_log` | `id, workspace_id, actor_id, action, resource, detail, created_at` | 审计 |

| ID | 任务 | 产出物 | 验收标准 | 关联 | 状态 |
|---|---|---|---|---|---|
| P2-01 | Flyway 初始化 + 上述表 DDL | `V1__platform_kernel.sql` | 本地 MySQL 8.4 基线迁移成功（10 张表） | ADR-001/004/005 | ✅ |
| P2-02 | 领域模型与 Repository 接口 | `domain/platform/**`（模型/仓储/SPI 无 Spring） | 内核可在无 Spring 环境单测 | INV-01 | ✅ |
| P2-03 | `TenantContext` + 租户边界 | `TenantContextFilter` + DAO 显式 `workspace_id` | 所有查询均带租户条件；跨租户返回不存在 | INV-03 | ✅ |
| P2-04 | EventStore（append / readFromSeq） | `EventStoreImpl`（`run.last_seq` 原子自增 + 事务） | seq 不重复；重放顺序正确 | ADR-001/003 | ✅ |
| P2-05 | Conversation / Turn / Run 服务 | `ConversationService` / `RunService` | 运行、取消、失败状态流转验证通过 | ADR-001 | ✅ |
| P2-06 | ArtifactService + LocalBlobStore | `ArtifactService` + `FileSystemBlobStore` | 相同内容只存一份；版本递增且 parent 正确 | ADR-004 | ✅ |
| P2-07 | API 契约（REST + SSE） | `KernelController` + `RunEventStreamer` + `docs/api/kernel.openapi.yaml` | 事件 id=`seq`；`Last-Event-ID` 续传；15s 心跳 | ADR-003 | ✅ |
| P2-08 | FakeAgentRuntime | `domain/platform/runtime/fake/FakeAgentRuntime` | 固定 5 个事件：started/2×delta/artifact/completed | ADR-002 | ✅ |
| P2-09 | 集成测试 | `KernelIntegrationTest`（5 条）+ curl 端到端 | 重放/续传/取消/跨租户/产物版本全部通过 | INV-02/07 | ✅ |
| P2-10 | 新旧表双写/迁移策略 | `docs/architecture/migration.md` | 旧接口未改；新表只增不删；回滚路径明确 | - | ✅ |

#### 2.2 API 契约（P2-07）

```
POST   /api/v1/workspaces/{wsId}/conversations
GET    /api/v1/conversations/{conversationId}
POST   /api/v1/conversations/{conversationId}/turns
GET    /api/v1/runs/{runId}/events?fromSeq=0        (SSE, Last-Event-ID)
POST   /api/v1/runs/{runId}/cancel
GET    /api/v1/artifacts/{artifactId}
GET    /api/v1/artifacts/{artifactId}/content
GET    /api/v1/conversations/{conversationId}/turns?cursor=
```

**Gate 2**

- [x] FakeRuntime 能跑完一个 turn 并产出 artifact
- [x] 事件从 `fromSeq=0` 重放，结果一致
- [x] 中途断开 SSE，用 `fromSeq` / `Last-Event-ID` 续传无丢失、无重复（curl 实测仅返回 seq 5）
- [x] 取消 run 后状态为 `CANCELLED`，不再产生事件（仅 `run.cancelled` 一条）
- [x] 用户 A 无法访问用户 B 的 conversation/run/artifact（guest vs user1 实测 + 单测）
- [x] `agent_event` 表可用 `(run_id, seq)` 幂等重放（唯一键 + 顺序读取）

> 2026-12-05：Gate 2 本地通过；端到端记录见 `docs/architecture/migration.md` 与本节验证项。

**风险**：想直接接 ADK，跳过 FakeRuntime。**对策**：FakeRuntime 是内核正确性的唯一隔离验证手段，必须做。

---

### Phase 3：DrawIO 接入新内核（8 天）

**目标**：把现有 DrawIO 链路迁到新内核，并解决 XML 协议脆弱问题。

**前置**：P2 Gate 通过。

| ID | 任务 | 产出物 | 验收标准 | 关联 | 状态 |
|---|---|---|---|---|---|
| P3-01 | 定义 `AgentRuntime` SPI | `domain/platform/runtime/AgentRuntime` | 接口不含 ADK 类型；新增 `cancel(runId)` | ADR-002 | ✅ |
| P3-02 | `AdkAgentRuntime` 骨架 | `infrastructure/adapter/runtime/adk/**` | 复用 `ChatService`；Disposable 取消上游 | ADR-002 | ✅ |
| P3-03 | ADK Event → AgentEvent 翻译器 | `AdkEventTranslator` | 覆盖 text/thought/tool/state/usage/error（4 条单测） | ADR-003 | ✅ |
| P3-04 | `MySQLSessionService` 归位 adapter | `infrastructure/adapter/session/**` | 构建通过，引用已更新 | INV-01 | ✅ |
| P3-05 | 语义图协议（node/edge/done） | `docs/architecture/drawio-protocol.md`；`agent-draw-io.yml` | 新 prompt 只输出 node/edge/done | ADR-003 | ✅ |
| P3-06 | `DiagramGraph` 领域模型 | `domain/packs/drawio/model/**` | 节点/连线去重，保持首次顺序 | - | ✅ |
| P3-07 | `DiagramValidator` | `domain/packs/drawio/validator/**` | 空图/保留 id/悬空边/自环/超限均拒绝 | INV-06 | ✅ |
| P3-08 | 确定性布局 | `domain/packs/drawio/layout/**` | 分层布局；同输入 XML 完全一致；无重叠 | - | ✅ |
| P3-09 | 服务端 XML 生成 | `domain/packs/drawio/render/DrawioXmlWriter` | 标准 mxfile；标签转义；shape 映射 | INV-06 | ✅ |
| P3-10 | Artifact 落库 + 版本 | `DrawioRuntime` 产出 `artifact.created` → `RunService` 落库 | 每轮一个版本；parent/hash/CAS 复用 P2 能力 | ADR-004 | ✅ |
| P3-11 | 前端改用 run 事件流 | `api/kernel.ts` + `hooks/useRunStream.ts` | SSE 解析、事件映射、取消、自动续传 | ADR-003 | ✅ |
| P3-12 | 断线重连 / 刷新恢复 | `useRunStream` + `fromSeq` | 断网 30s 内自动续传；刷新后检出执行中的 run | INV-02 | ✅ |
| P3-13 | 历史版本 UI 对接新 API | `drawio/page.tsx` 历史面板 | 合并 `platform_asset` 与内核 artifact；列表只拉元数据，按需拉内容 | ADR-004 | ✅ |
| P3-14 | 删除前端自拼 XML 逻辑 | `drawio/page.tsx` | 内核链路不再使用 `accumulatedNodes` 拼装，只消费 `drawio_done` 完整 XML | INV-06 | ✅ |
| P3-15 | 协议兼容与灰度 | `NEXT_PUBLIC_KERNEL_DRAWIO` / `aw.kernel.drawio` | 新旧链路可随时切换，未开启时行为不变 | - | ✅ |

**Gate 3**

- [x] DrawIO 主链路（内核开关打开）全流程走新内核；旧 `/chat_stream` 保留灰度，可随时下线
- [x] 刷新页面后能看到进行中的 run 并续传（`demo-slow` 实测）
- [x] 服务端生成的 XML 在 20 个生成样例上 100% 可解析（`DrawioPipelineTest`）
- [x] 内核链路不再出现「accumulated + done 兜底」拼装；旧链路代码仅作灰度保留
- [x] 取消后 run 进入 CANCELLED，上游 runtime 收到 cancel（`demo-slow` 实测）
- [x] 同一 turn 重复 / 并发 start 只执行一次（ADR-011，`start_claimed_at` 抢占）
- [x] 真实模型（`platform.drawio.runtime=adk`）回归：本地一次对话产出 12 节点 / 11 连线，产物 5604B，无控制台报错

> 2026-12-05：P3-11~P3-15 完成，Gate 3 全部通过；start 幂等由 ADR-011 落实（V2 迁移）。
> 前端灰度开关与验证记录见 `docs/architecture/migration.md` 第 8 节。

**风险**：前端改造量大。**对策**：先做 `useRunStream` 适配层，页面其余部分不动；历史版本可分两次上线。

---

### Phase 4：DrawIO 生产化（4 天）

**目标**：让 DrawIO 达到「可对外使用」的质量，同时把评测和观测基建立起来。

**前置**：P3 Gate 通过。

> **P4 入口门禁（P3 遗留）** —— 2026-12-05 已全部通过
> 1. ✅ 真实模型回归：`platform.drawio.runtime=adk` 跑通 1 次对话（12 节点 / 11 连线）。
> 2. ✅ `startRun` 幂等：`start_claimed_at` 抢占，重复 / 并发 start 只执行一次（ADR-011）。

| ID | 任务 | 产出物 | 验收标准 | 关联 | 状态 |
|---|---|---|---|---|---|
| P4-01 | `ContextBuilder`（L1 token 预算） | `platform/context/**` | 超预算按优先级裁剪 | ADR-007 | ✅ |
| P4-02 | L2 结构化会话状态 | `conversation.state` + schema | 下一轮能读到图模型/需求/待办 | ADR-007 | ✅ |
| P4-03 | Reviewer 接入工作流 | `agent-draw-io.yml` + 适配 | 只做一次修正；不重复出全量 XML | - | ✅ |
| P4-04 | Skills 按 pack 隔离 | `packs/drawio/skills/**` | DrawIO 上下文不含 PPT/PDF 技能 | - | ✅ |
| P4-05 | 20 条评测集 | `packs/drawio/eval/**` | 覆盖 UML/时序/架构/流程 | - | ✅ |
| P4-06 | 评测 runner + 指标 | `eval/runner` | 输出合法率/重叠率/耗时/token | - | ✅ |
| P4-07 | OTel spans | `ObservabilityConfig` | trace 含 turn/run/agent 维度 | ADR-006 | ✅ |
| P4-08 | `RunBudget` 强制 | `AdkAgentRuntime` 检查 | 超时/超 token/超事件数即终止 | ADR-008 | ✅ |
| P4-09 | 结构化错误码 | `ErrorCode` 枚举 | 前端可按 code 展示 | - | ✅ |
| P4-10 | 成本/延迟看板 | Phoenix/Jaeger + 简单面板 | 能看单 run 的 token 与耗时 | ADR-006 | ✅ |

**评测基线（先记录，后优化）**

| 指标 | 目标 |
|---|---|
| XML 合法率 | ≥ 99% |
| 渲染成功率 | ≥ 98% |
| 节点重叠率 | ≤ 5% |
| 首 token 延迟 P95 | 记录基线 |
| 单图 token 成本 | 记录基线 |
| 单图端到端耗时 P95 | 记录基线 |

**Gate 4**

- [x] 20 条评测集可一键运行并输出报告（`./scripts/eval-drawio.sh`，20/20）
- [x] 关键指标达到目标或有明确改进计划（合法率 100%，重叠率 0%，P95 1ms）
- [x] 任意 run 可在 trace 中还原完整调用链（`RunTracer` + OTel，默认关闭）
- [x] 超预算 run 被正确终止并记录原因（`RunBudget` + `BUDGET_EXCEEDED`，P4-08）
- [x] Reviewer 不导致无限循环（工作流串行、只执行一次修正，P4-03）

**风险**：评测集写得太理想化。**对策**：从真实用户 prompt 和历史失败案例里挑，不要自己编。

---

### Phase 4.5：入口分诊（Triage Router）(1 天)

**目标**：把「先判断意图」从绘图流水线里拆出来：知识问答由入口 agent 直接回答，
只有绘图请求才通过 ADK 原生 `transfer_to_agent` 进入 `sequential_draw_process`。

**前置**：P4 Gate 通过。

> **为什么独立成 P4.5，不塞进 P5**
> 1. P5 的成功标准是「DrawIO 行为不变」，而分诊路由必然改变行为（问答不再走 3 次调用）。
> 2. P5-02 要定义 `ScenarioPack`，契约里必然包含 agent 图拓扑；必须先定图模型，再抽契约。
> 3. 两层改动不重叠：P5 动 `platform/*`、`packs/*` 抽象；P4.5 动 `armory/node/*`、YAML、事件消费。

| ID | 任务 | 产出物 | 验收标准 | 关联 | 状态 |
|---|---|---|---|---|---|
| P4.5-01 | ADR：入口分诊 + 拓扑无关契约 | `ADR-012-triage-router.md` | 明确 pack 契约不得假定固定串行拓扑 | ADR-010 | ✅ |
| P4.5-02 | `RootAgentNode` + `sub-agents` 支持 | `armory/node/RootAgentNode`、`AiAgentConfigTableVO` | 工作流之后构建 root；带子节点 agent 不被工作流引用 | - | ✅ |
| P4.5-03 | YAML 拓扑切换 | `agent-draw-io.yml` | 新增 `agent_router`；workflow 变 `[drawer, reviewer]`；`runner.agent-name` 切换 | - | ✅ |
| P4.5-04 | 指令重写 | `agent-draw-io.yml` | router 只做路由；drawer 直接读取对话上下文整理需求 | - | ✅ |
| P4.5-05 | 双链路适配 + 确定性兜底 | `RouterGuard`、`AgentServiceController`、`kernel.ts` | 问答正文只在主气泡；绘制路径不重复/不漏 | ADR-012 | ✅ |
| P4.5-06 | 路由正确率指标 | `packs/drawio/eval/routing-cases.json` + `RoutingEval` | 录制输出下路由判定正确率 100%（28 条） | - | ✅ |

**关键实现约束（详见 ADR-012）**

- 入口 agent 必须使用关闭 Spring AI 内部工具执行的 `routerChatModel`，
  否则 ADK 的 `transfer_to_agent` 拿不到 `ToolContext`，转移必然失败。
- MCP / 技能工具用 `ToolConverter` 转成 ADK 工具挂到入口 agent 上。
- `RouterGuard` 只在「模型明确承诺绘图但没调工具」时强制转移，子智能体多于一个时不启用。

**Gate 4.5**

- [x] 知识问答一次模型调用返回，正文不出现节点/连线或内部绘图分析
- [x] 绘图节点数、连线数与 P4 基线一致（drawer + reviewer 不变）
- [x] 旧链路 `/api/v1/agent/chat_stream` 与内核链路均通过编译 + 单测
- [x] `RouterGuardTest` / `RoutingEvalTest` 全绿
- [x] `agent-ppt.yml` 无 `sub-agents` 时 `RootAgentNode` 为空操作，行为不变
- [x] `ScenarioPack` 契约可表达该拓扑而不需要 router 特殊分支（ADR-012 第 5 节）
- [x] 浏览器回归：重启后端（Flyway V5 + 新类）后，两条链路各跑一轮问答与绘图

**Gate 4.5 结论：通过（2026-12-09）**

- 旧链路 `/chat_stream`：知识问答一次调用返回正文、无节点/连线与内部绘图分析；绘图节点数与 P4 基线一致。
- 内核链路 `/kernel/conversations + turns + runs`：问答正文只在主气泡、不重复；绘图正常产出成果卡片。
- 回归过程中修复的两个阻断问题：
  1. `kernel.ts` 把 `partial=true` 增量与 `partial=false` 聚合全文同时拼入缓冲，导致回答整段重复（见 2026-12-09 记录）。
  2. 设备级游客 `workspace_id` 41 字符超出 `VARCHAR(36)`，内核建会话 500（见 2026-12-09 记录）。

**风险**：ADK `AutoFlow` 语义随版本变化。**对策**：升级 ADK 前先跑 `RouterGuardTest` + 两条链路 smoke。

---

### Phase 5：抽内核（5 天）

**目标**：从 DrawIO 的实现里提炼通用能力，形成 Scenario Pack 契约。

**前置**：P4 Gate 通过。

| ID | 任务 | 产出物 | 验收标准 | 关联 | 状态 |
|---|---|---|---|---|---|
| P5-01 | 识别 DrawIO 特有点 | `docs/architecture/drawio-specifics.md` | 列出「哪些必须留在 pack」 | - | ⬜ |
| P5-02 | 定义 `ScenarioPack` 接口 | `domain/pack/ScenarioPack` | 含 definition/validator/renderer/eval | ADR-010 | ⬜ |
| P5-03 | `PackRegistry` 加载器 | `infrastructure/pack/**` | 扫描 `packs/*/pack.yaml` 注册 | ADR-010 | ⬜ |
| P5-04 | 通用 `ContextBuilder` | `platform/context/**` | DrawIO/PPT 都能用 | ADR-007 | ⬜ |
| P5-05 | Memory L3 表 + 接口 + 空实现 | `platform/memory/**` | 抽取/检索接口可注入 | ADR-007 | ⬜ |
| P5-06 | `PolicyService` + 简版 RBAC | `platform/policy/**` | 归属/能力校验可复用 | ADR-009 | ⬜ |
| P5-07 | `QuotaService` 接口 | `platform/quota/**` | 先记录用量，不拦截 | ADR-008 | ⬜ |
| P5-08 | 补全 ArchUnit 规则 | `architecture-test` | INV-01/03/08 全部被守护 | INV-01/08 | ⬜ |
| P5-09 | DrawIO 回归 | 回归报告 | 功能与 P4 完全一致 | INV-08 | ⬜ |
| P5-10 | 包结构整理 | 目录调整 | 内核中无 `drawio` 字样 | INV-08 | ⬜ |

**Gate 5**

- [ ] `domain` 中搜索不到 `drawio` / `ppt` 业务词
- [ ] DrawIO 功能回归全绿
- [ ] 新增一个空 pack 能被注册并出现在 API 中
- [ ] ArchUnit 全部通过
- [ ] 每个 DrawIO 特有点都有归属说明（pack 内 or 内核通用）

**风险**：抽象过早/过度。**对策**：只抽「DrawIO 已经用了两次以上」或「PPT 明确会复用」的能力；其余留在 pack。

---

### Phase 6：PPT 迁移验证（5 天）

**目标**：用 Scenario Pack 重写 PPT，**不允许修改内核**。这是架构的验金石。

**前置**：P5 Gate 通过。

| ID | 任务 | 产出物 | 验收标准 | 关联 | 状态 |
|---|---|---|---|---|---|
| P6-01 | 创建 `packs/ppt/` 骨架 | `pack.yaml` + `agent.yml` | 能被 PackRegistry 加载 | ADR-010 | ⬜ |
| P6-02 | 迁移 PPT agent 配置 | `agent-ppt.yml` → pack | 行为与旧版一致 | - | ⬜ |
| P6-03 | `PptValidator` | `packs/ppt/validator` | 结构/越界/空页被拒 | INV-06 | ⬜ |
| P6-04 | `PptRenderer` | `packs/ppt/renderer` | 前端可渲染 | ADR-010 | ⬜ |
| P6-05 | 前端工作台复用 | `features/workspace/**` | 与 DrawIO 共用会话/历史/流 | - | ⬜ |
| P6-06 | 差异登记 | `docs/architecture/ppt-diff.md` | 记录所有「必须改内核」的点 | - | ⬜ |
| P6-07 | 零内核改动验收 | diff 报告 | 内核改动 = 0，或已回写 ADR | INV-08 | ⬜ |
| P6-08 | PPT 评测集 | `packs/ppt/eval/**` | 至少 10 条 | - | ⬜ |

**Gate 6**

- [ ] PPT 全流程走新内核
- [ ] 内核代码 diff 为 0；若不为 0，每个改动都有 ADR 说明
- [ ] PPT 与 DrawIO 共用会话列表、历史、流式传输
- [ ] 两个场景互不影响（改一个不坏另一个）

**风险**：为了迁就 PPT 改内核，导致抽象被污染。**对策**：所有内核改动必须先判定「是抽象缺陷还是场景特例」；场景特例一律进 pack。

---

### Phase 7：框架化（10 天+）

**目标**：让「加一个场景」变成真正的低成本操作。

**前置**：P6 Gate 通过。

| ID | 任务 | 产出物 | 验收标准 | 关联 | 状态 |
|---|---|---|---|---|---|
| P7-01 | YAML schema + 启动校验 | `agent-config.schema.json` | 错配置启动即报错且信息清晰 | - | ⬜ |
| P7-02 | dev 配置热重载 | `ConfigReloadService` | 改 YAML 不重启生效 | - | ⬜ |
| P7-03 | Hooks / 扩展点 | `pack/hooks` | 场景可挂 pre/post turn | ADR-010 | ⬜ |
| P7-04 | 快速开始文档 | `docs/getting-started.md` | 新人 30 分钟跑通 | - | ⬜ |
| P7-05 | 新增场景指南 | `docs/guides/add-a-pack.md` | 按步骤能加 hello-world | ADR-010 | ⬜ |
| P7-06 | hello-world 示例包 | `packs/hello/` | 10 分钟可跑 | - | ⬜ |
| P7-07 | 协议文档 v1 冻结 | `docs/protocol/events-v1.md` | 前后端共同遵守 | ADR-003 | ⬜ |
| P7-08 | 多租户完善 | 邀请/成员/角色 | 一个 workspace 多用户 | ADR-005 | ⬜ |
| P7-09 | 配额/用量看板 | `quota_usage` 汇总 | 按 workspace/user 可查 | ADR-008 | ⬜ |
| P7-10 | 观测看板与告警 | dashboard + alert rules | 错误率/延迟/成本可告警 | ADR-006 | ⬜ |
| P7-11 | 发布 checklist | `docs/release.md` | 版本号/迁移/回滚明确 | - | ⬜ |
| P7-12 | 开源准备（可选） | LICENSE / CONTRIBUTING | 可对外发布 | - | ⬜ |

**Gate 7**

- [ ] 新人按文档 1 天内完成一个 hello-world pack
- [ ] 新增 pack 不需要改内核、不需要改前端主框架
- [ ] 配置错误有明确报错和修复建议
- [ ] 协议 v1 文档冻结，有版本号
- [ ] 有至少 2 个真实场景（DrawIO + PPT）跑在同一内核上

---

## 5. 进度看板

### 5.1 总览

| 阶段 | 任务数 | 已完成 | 进行中 | 状态 | 开始 | 完成 |
|---|---|---|---|---|---|---|
| P0 基线与治理 | 6 | 6 | 0 | ✅ | 2026-12-05 | 2026-12-05 |
| P1 安全止血 | 13 | 11 | 0 | 🟨 | 2026-12-05 | - |
| P2 内核最小闭环 | 10 | 10 | 0 | ✅ | 2026-12-05 | 2026-12-05 |
| P3 DrawIO 接入 | 15 | 15 | 0 | ✅ | 2026-12-05 | 2026-12-05 |
| P4 DrawIO 生产化 | 10 | 10 | 0 | ✅ | 2026-12-05 | 2026-12-05 |
| P4.5 入口分诊 | 6 | 6 | 0 | ✅ | 2026-12-08 | 2026-12-09 |
| P5 抽内核 | 10 | 0 | 0 | ⬜ | - | - |
| P6 PPT 验证 | 8 | 0 | 0 | ⬜ | - | - |
| P7 框架化 | 12 | 0 | 0 | ⬜ | - | - |

> 统计规则：只有「验收标准」全部满足才算 ✅。

### 5.2 已完成事项（历史）

| 日期 | 事项 | 产出 |
|---|---|---|
| 2026-12-04 | 完成代码评审 | `docs/reviews/2026-12-04-code-review.md` |
| 2026-12-04 | 完成目标架构设计 | `docs/architecture/platform-evolution.md` |
| 2026-12-04 | 完成执行计划 | 本文件 |
| 2026-12-05 | P0 基线与治理完成 | `docs/adr/`（模板 + 10 篇 ADR）、`.github/workflows/ci.yml`、`scripts/ci-local.sh`、`architecture-test` 模块、`docs/dev-ops/git-convention.md` |
| 2026-12-05 | P1-08 / P1-09 完成 | `SafeUrlValidator` + `LogMasker`；两个自定义模型请求入口接入校验；15 条 SSRF 单测；PPT 移除 `dangerouslySetInnerHTML` |
| 2026-12-05 | P1-03 / P1-04 完成 | 所有 `agent-*.yml`、数据库密码改环境变量；关闭 Maven filtering；新增 `.local-config.yml`（gitignore）与 `env.example` |
| 2026-12-05 | P1-05 / P1-06 / P1-07 / P1-12 完成 | Spring Security + JWT + HttpOnly Cookie；控制器统一从 token 取身份；会话/资产归属校验；CORS 白名单 |
| 2026-12-05 | P1-10 / P1-11 / P1-13 完成 | Logback 统一脱敏；删除静态 `CustomApiConfigManager`，配置进 ADK session state；JWT 6 条 + 归属 5 条单测、XSS 守卫 |
| 2026-12-05 | P2 内核最小闭环完成 | `V1__platform_kernel.sql`（10 表）、`AgentRuntime` SPI + `FakeAgentRuntime`、`EventStoreImpl`、`ConversationService`/`RunService`/`ArtifactService`、`FileSystemBlobStore`、`KernelController` + SSE、`KernelIntegrationTest`、`docs/api/kernel.openapi.yaml`、`docs/architecture/migration.md` |

### 5.3 进度更新日志

> 每周五或每完成一个任务后追加一行。

| 日期 | 阶段 | 完成内容 | 下周计划 | 备注 |
|---|---|---|---|---|
| 2026-12-04 | 规划 | 文档三件套完成 | 开始 P0 | 等待确认后启动 |
| 2026-12-05 | P0 | ADR 模板 + 10 篇 ADR、CI、ArchUnit、Git 规范；`compile` 与架构测试通过 | 开始 P1 安全止血 | Gate 0 通过 |
| 2026-12-05 | P1 | 安全 Runbook；PPT XSS；SSRF + 白名单；配置占位符化；JWT + HttpOnly Cookie；归属校验；日志脱敏；静态 Map 移除；26 条安全单测 | 进入 P2 内核最小闭环 | P1-01/02 延期（本地阶段 + 重建仓库） |
| 2026-12-05 | P2 | Flyway 10 张内核表；AgentRuntime SPI + FakeRuntime；EventStore 原子 seq；Conversation/Turn/Run/Artifact 服务；CAS blob；REST + SSE 续传；5 条内核集成测试 + curl 端到端 | 进入 P3 DrawIO 接入 | Gate 2 通过；旧接口未改 |
| 2026-12-05 | P3（后端） | ADK 适配器 + 事件翻译 + 取消；MySQLSessionService 归位；DrawIO 语义图协议、校验、确定性布局、服务端 XML、`DrawioRuntime` 产物；18 条新单测 | 前端 run 事件流与历史版本 | 旧 `/agent/**` 未动；`platform.drawio.runtime` 可切 fake/adk |
| 2026-12-05 | P3（前端） | `api/kernel.ts`（会话映射、SSE 解析、续传、取消）、`useRunStream`、历史面板合并内核 artifact、内核链路移除前端 XML 拼装、灰度开关；浏览器 E2E 验证流式/刷新续传/取消/历史版本 | 进入 P4 DrawIO 生产化 | Gate 3 主体通过；真实模型回归与 start 幂等列为 P4 门禁 |
| 2026-12-05 | P3 Gate 收口 | 真实模型（adk）回归：12 节点 / 11 连线；`start_claimed_at` 抢占实现 start 幂等（V2 迁移 + ADR-011 + 2 条集成测试）；并发 4 次 start 只产生 13 事件 / 1 产物 | 进入 P4 DrawIO 生产化 | Gate 3 全部通过 |
| 2026-12-05 | P4-08 | `RunBudget` + `BudgetedRuntime`（事件/token/工具调用/超时四维），超限 `BUDGET_EXCEEDED`；`BlockingEventStream` 保证超限前已产生事件不丢；配置 `platform.run-budget.*`；7 单测 + 1 集成测试 + 本地 5 事件预算实测 | 继续 P4-01/02 | Gate 4「超预算 run 正确终止」达成 |
| 2026-12-05 | P4-01 | `ContextBuilder` + `TokenEstimator`：系统指令/输入必需，L2 状态优先于历史，超预算从旧到新裁剪、单条超长按比例截断；6 单测 | 继续 P4-02 | 裁剪优先级可解释 |
| 2026-12-05 | P4-02 | `conversation.state_json`（V3）+ `ConversationState`/`Merger`/`Service`：`state.delta` 与 `artifact.created` 双路投影；DrawIO 运行时输出图模型摘要；下一轮注入 L1 上下文；6 单测 + 1 集成测试 + 本地两轮对话验证（4 节点/4 连线，lastSeq=13） | 继续 P4-03 | 下一轮只读语义摘要，不读整份 XML |
| 2026-12-05 | P4-03 | Reviewer 接入 `sequential_draw_process`（分析→绘图→一次修正），移除 loop 工作流；`DrawioRuntime` 按 author 分段累积，结束时从后往前取最后一个可解析的语义图（reviewer 修正优先、无图时退回 drawer）；3 单测 | 继续 P4-04 | 工作流层面无循环，修正最多一次 |
| 2026-12-05 | P4-04 | `agent/skills/` 按 pack 拆为 `drawio/`、`ppt/`、`shared/`；DrawIO/PPT 只加载各自子目录，demo/only-one 用 `shared`；避免上下文混入无关技能 | 继续 P4-05 | 技能按 pack 隔离 |
| 2026-12-05 | P4-05/P4-06 | `packs/drawio/eval`：20 条评测集（流程 10 / UML 3 / 时序 3 / 架构 4，含边界用例）；`EvalCase`/`EvalRunner`/`EvalResult`/`EvalCaseLoader`/`EvalMain`；`scripts/eval-drawio.sh` + CI 接入；实测 20/20、合法率 100%、重叠率 0%、P95 1ms | 继续 P4-07 | 指标可量化、可回归 |
| 2026-12-05 | P4-07 | `RunTracer` 抽象（domain）+ `OtelRunTracer`（infra）+ `ObservabilityConfiguration`（trigger，默认关闭）；run 级 span 带 workspace/conversation/turn/run/agent 维度，artifact/usage/tool 映射为 span 事件与属性；失败写 `errorCode`；2 单测 + 2 集成测试 | 继续 P4-09/10 | 任意 run 可在 trace 中还原调用链 |
| 2026-12-05 | P4-09 | `ErrorCode` 枚举（13 个稳定码）+ `RunService.fail` 沿 cause 链映射；`run.failed` 事件带 `errorCode` + `message`；前端展示「消息（code）」；6 单测 + 1 集成测试 | 继续 P4-10 | 前端可按 code 分支、按 message 展示 |
| 2026-12-05 | P4-10 | `RunMetrics` 从事件日志投影（token/耗时/工具调用/产物数）；`GET /runs/{id}/metrics` 与 `GET /conversations/{id}/metrics`；前端历史面板按 turnId 展示每轮 token 与耗时；3 单测 + 1 集成测试 | P4 收口 | 成本/延迟可观测，不额外建表 |
| 2026-12-06 | 体验修复（第一轮） | 成果卡片按 `kernelArtifactId` 恢复；`text.delta` 不再污染思考过程；移除「生成新版」右侧 ➕；导出弹窗支持多版本选择 + 内嵌预览；脏会话清理 | DrawIO 真实反馈第二轮 | `tsc` 通过；CI 0 error |
| 2026-12-06 | 体验修复（第二轮） | 导出弹窗改为「左配置 / 右预览」；隐藏 viewer 的 Text Outline；`foreignObject → <text>` 修复 PNG taint（`getScreenCTM` 反算坐标）；预览显示棋盘格/白底、倍率与输出尺寸；画布上下文引用当前预览版本并显示标题 chip；成果卡片与历史列表统一用本轮用户指令命名（`artifact.created` 带 `turnId`）；纯文字问答：analyst 输出 chat JSON、前端容错解析（兼容未转义引号） | 继续体验修复 | 浏览器验证：PNG/SVG/drawio 导出、2x/3x、透明/白底、上下文改名 v3、RAG 问答；`DrawioRuntimeTest` 通过；`tsc` 通过；CI 0 error / 28 warning |
| 2026-12-06 | 体验修复（第三轮） | 统一 `api/http.ts`：`ApiError` + `throwHttpError`，401 清本地登录缓存并 `replace('/login?expired=1')`（登录页显示「登录状态已过期」；登录失败仍是 200 + `UN_ERROR`，不误触发）；顶部胶囊去掉 `viewer-static`，改为「当前画布 · 标题 · vN · n 节点 · m 连线」；PNG 增加 4x，`getSvg(scale)` 直接生成目标分辨率 SVG 再按自然尺寸栅格化（避免小图放大模糊），超大画布保护；图表标题改为模型在 `done.title` 输出并透传（`DiagramGraph`/`DiagramStreamParser`/`DrawioXmlWriter`/`DrawioRuntime` → `artifact.created.title` → `artifact.title`（V4 迁移）→ 前端 `kernelTitle`），回退标题去掉「请帮我/绘制」等指令词且不再用省略号；新增全局 toast（`role=alert`），智能体列表加载失败、聊天/流式/会话重建/运行错误全部改弹窗，不再污染对话正文；Text Outline 的 MutationObserver 改为活到组件卸载；analyst 指令明确「绘图 / 改图优先」，避免把简单绘图请求误判成 chat 方案说明 | DrawIO 体验修复收尾，回到 P5 | 浏览器验证：401 自动跳登录并提示、错误密码不误跳、胶囊显示 v2/8 节点/8 连线、4x 输出 1436×276、卡片与历史标题为「登录流程图」「请假审批流程图」、断后端时仅弹窗；`DrawioRuntimeTest` 7/7、domain/trigger/architecture 测试通过、eval 通过、`tsc` 通过、CI 0 error / 28 warning |
| 2026-12-06 | 体验修复（第四轮） | **设计思路**：旧链路在 `done` 时把 analyst 的整段输出补发成对话文本并硬编码 `**设计思路**` 前缀——绘图意图下 analyst 输出的是内部绘图需求分析，与图表无关；改为仅当 analyst 输出真正的 `chat`/`user` JSON（知识问答 / 追问）时才补发，且去掉硬编码前缀；analyst 的绘图分析不再以 `token` 实时流出（旧链路 `processAndSendLine` 与内核链路 `kernel.ts` 的 `text.delta` 双端拦截）。**卡死**：兼容网关流式 `tool_call` 的 `function.name` 为空，Spring AI `DefaultToolCallingManager` 对 name 调 `equals()` 抛 NPE，整条 run 失败、前端无后续；新增 `SafeToolCallingManager` + `SafeToolExecutionEligibilityPredicate`，只有存在合法 `tool_call` 才触发内部执行、执行前剔除畸形调用（保留正常 MCP 工具能力），在 `ChatModelNode` 构建 `OpenAiChatModel` 时接入，补 5 个单测。**导出弹窗**：删除左侧底部冗余信息卡片（`selectedExportOption` 预览角标保留）；`exportOptions` 改为按 `kernelArtifactId`/`assetId`/XML 去重，且仅在对话内没有任何成果时才把当前画布补成唯一选项，修复「2 张图显示 3 个版本」。**上下文引用**：输入框支持「画布 / 文本片段 / 附件」三类引用（chip 列表可增删），拼装成结构化上下文附在用户要求之前。**输入框重构**：参考 opencode 把模型选择、添加上下文、发送/停止收敛到 composer 底部工具栏，引用 chip 显示在输入框上方 | DrawIO 体验修复收尾，回到 P5 | `SafeToolCallingManagerTest` 5/5、domain 全套测试通过（含 DrawioRuntimeTest 7/7）、trigger 测试通过；`tsc` 通过；CI 0 error / 28 warning；**浏览器回归全通过**：纯文字问答无「设计思路」前缀且回答完整；「画一个简单的用户登录流程图」正常生成 v1（7 节点 7 连线）、「再加上一个记住密码的分支」生成 v2（8 节点 9 连线），全程无卡死；导出弹窗删除冗余卡片，2 个成果显示「2 个版本可选」（v2 + v1），1 个成果显示「当前图表」；`+` 菜单三项（引用当前画布 / 粘贴文本片段 / 上传文本附件）可用，画布 chip + 文本 chip 可增删，DB `turn.user_input` 确认 `[参考画布]` XML、`[参考文本]` 片段、`[用户要求]` 均正确拼装，带引用请求生成 v3；composer 内嵌模型下拉、`+` 菜单、Enter 提示、圆形发送按钮齐全；后端日志 `toolName is null` NPE 归零（仅首轮网关瞬时 502，重试即成功）；console 0 error |
| 2026-12-06 | 体验修复（第五轮） | **分组丢失**：`drawio_groups` 的保存 effect 在挂载时用初始值 `[DEFAULT_GROUP]` 覆盖了 localStorage 里已保存的分组（React StrictMode 下 effect 跑两遍，加载与保存同批提交，`ref` 挡不住），表现为「新建分组后返回工作台再进入，分组不见了，但最近创作仍有会话成果」。修复：新增 `groupsHydrated` state，读回前绝不写回；`sessions` 同样加 `sessionsHydrated` 守卫（顺带修复「删空会话无法持久化空列表」）。**续聊中断 + 失忆**：旧链路 `processAndSendLine` 只认旧协议 `drawio_node/drawio_edge/drawio_done`，而 YAML 已改为语义协议 `node/edge/done`——语义 JSON 全落到 `status` 分支，前端收不到节点，误判「未收到有效响应」后 `setSessionId('')`，下一句被当成新会话（后端日志：21:08:54 `onCompletion` → 21:09:29 `创建会话` 新 sessionId），于是「继续任务」完全失忆。修复三处：① 旧链路新增语义协议分支，按 phase（drawing/reviewing）分桶累积，`done` 时用 `DrawioPipeline` 服务端生成 XML 并以 `drawio_done` 下发（reviewer 修正稿优先、失败回退 drawer 初稿，全部失败才发 error chunk）；② 前端不再因「无产出」清 `sessionId`，`sessionMissing` 只在错误文案明确是 `Session not found` 时才重建会话；③ 对话内异常展示：`Message` 新增 `error` 字段，`error` chunk / `onStreamError` / 发送异常 / 无有效响应统一渲染成红色告警行（`AlertTriangle` + `#B42318`），顶部 toast 保留为辅助，参考 opencode。**上下文用量**：composer 底部新增「上下文 N%」徽章 + hover 明细（已用/窗口/剩余），数据优先取内核 `RunMetrics.promptTokens`，旧链路或 usage 缺失时按「字符数/4」估算并标注；**后端补真实压缩**：接入 ADK 1.14.0 `EventsCompactionConfig` + `LlmEventSummarizer`，`token-threshold` 超限时把较早轮次滚动总结成 compaction 事件、只保留最近 N 条原文（`adk.compaction.*`，默认关闭），通过 `App` 装配传入 `Runner` | DrawIO 第五轮反馈收口；记忆/上下文框架已具备，P5 仍暂停 | `tsc` 通过、eslint 0 error；domain 84 测试全绿；trigger 编译通过；**浏览器验证**：新建分组两次 reload 后仍在（storage + DOM 一致）；`上下文 30%` 徽章显示，hover 明细为「已用 38,583 / 窗口 128,000 / 剩余 89,417 tokens」；注入 error 消息后渲染红色告警行（`rgb(180,35,24)` + 告警图标）且 console 0 error |
| 2026-12-06 | 体验修复（第五轮·补充） | **长回答截断丢正文**：交替「画图 / 解释术语」时，`designNotes` 按 `DESIGN_NOTES_MAX=800` 字符截断收集——长回答（如解释流程设计，>1500 字）被截成没有闭合引号的半截 JSON，`JSON.parseObject` 抛 `invalid escape character EOI`（后端日志 `补发回答失败`），前端收不到正文 → 显示「未收到有效响应」。修复：① 收集上限改为 64k 纯内存保护，不再用它截断正文；② 新增 `extractChatAnswerLenient` 容错提取（与内核链路 `DrawioRuntime.extractChatAnswer` 同策略）：严格解析失败后从「第一个引号 ~ 最后一个引号/结尾」提取，处理中文引号、`\n` 转义、截断残留；③ 补发正文上限改为 4000 字符按段落边界裁剪（段落 → 句号 → 硬截断），宁可略短也不能没有回答；④ 语义图 JSON（node/edge）与内部绘图分析明确不补发 | 长回答场景回归 | `ChatAnswerLenientTest` 6/6（含日志真实截断文本回归）；domain 84 + trigger 21 全绿 |

| 2026-12-07 | 体验修复（第六轮） | **①上下文占比是估算**：流式请求从未向网关声明 `stream_options.include_usage`，OpenAI 兼容网关只在流式最后一个分片带 usage，因此 `promptTokens` 恒为 0，前端只能按「字符数/4」估算。修复三层：`ChatModelNode` 构建 `OpenAiChatModel` 时 `OpenAiChatOptions.streamUsage(true)`；`MyMessageConverter` 重建自定义模型 options 时继承/补上 `StreamOptions.INCLUDE_USAGE`（否则选自定义模型又丢）；旧链路 `AgentServiceController` 把 `event.usageMetadata()` 以 `phase=usage` 分片透传；前端新增 `liveUsage` 取本轮「单次最大 prompt tokens」= 上下文真实占用（多 agent 串行时不能累加，那是账单口径），`RunMetrics` 同步新增 `contextTokens` 投影，估算仅在彻底拿不到 usage 时兜底并在 hover 里标注。**②自定义模型是否落库不明确**：正式账号本就写 `platform_model_config`，但 `selected` 从未落库（`saveCustomModels` 在 `setSelectedCustomModelId` 生效前读取 state，拿到旧值）→ 刷新后选中态丢失；改为 `saveCustomModels(models, selectedId)` 显式传选中项，并新增 `selectCustomModel`，弹窗顶部按账号类型明示「云端数据库 / 仅当前浏览器」。**③手动微调后导出仍是原图**：`commitEditorXml` 只写 `session.drawIoXml`，而 `currentXml` 优先级是 `previewXml > streamingXml > session.drawIoXml`，微调前点开过历史版本就会一直被旧 `previewXml` 盖住；且导出目标只从 `messages` 构建，微调版根本不在列表里。修复：`Session.manualEditedAt`（V5 迁移 + `platform_session.manual_edited_at`，随会话持久化），保存微调时清空历史预览，`exportOptions` 在微调版与最新产物不同时单独列出「（手动微调）」版本；新一轮生成 / 续传完成会清掉该标记，避免出现过期幻影版本。**④多份流程图同名**：`artifactTitleFor` 在模型没给标题时回退到会话名/「图表」，两轮不同图会重名；新增 `xmlContentHint`（取前 3 个节点标签）做内容指纹，标题笼统时直接用指纹，导出列表对重复标题追加「vN · 时间」。**⑤导出不能选版本、无时间**：导出弹窗版本项与卡片均展示 `formatVersionTime`，导出文件名追加时间戳（`-MMDD-HHmm`）避免互相覆盖。**⑥遮挡 / 跳动 / 预览太小**：画布头部与历史下拉提到 `z-30/z-50`（原来被画布 `overflow-hidden` 裁切遮挡）；导出弹窗从 `max-h-[92vh]` 改固定 `h-[92vh]`，预览容器固定 `min-h-[300px]` + `overflow-auto`，切换版本不再抖动；预览新增 50%–400% 缩放与「放大」（隐藏左栏铺满弹窗）；`DrawioViewer.measureContent` 改用 `getScreenCTM().inverse()` 换算到 SVG 用户坐标系，保证预览缩放不影响导出分辨率与裁切 | DrawIO 第六轮反馈收口；P5 仍暂停 | `tsc --noEmit` 通过；eslint 0 error / 12 warning；domain 87 测试全绿（含 `RunMetricsTest` 新增 `contextTokens` 断言）；api/infra/domain/trigger 编译 BUILD SUCCESS；实测网关 `stream_options.include_usage` 返回 `usage.prompt_tokens`，验证修复路径成立 |

| 2026-12-08 | 多模态 + 引用体验 | **设备级游客身份**：`AuthUser.guest(deviceId)` → `guest_<deviceId>` / `ws_guest_<deviceId>`，登录请求带 `deviceId`；无 deviceId 退回共享 `guest`；前端 `getDeviceId()` 持久化设备号，旧共享游客桶首次读取时一次性迁移。**删除会话不消失**：前端 `deleted_sessions` 墓碑（30 天 TTL）过滤最近创作/本地缓存/远端合并；后端 `ConversationService.delete` 级联 turn/run/event/artifact，`sessionDelete` 带 `kernelConversationId`。**多模态端到端**：`KernelAppendTurnRequest.attachments`（base64）→ `turn.attachments_json`（V6 迁移）→ `RunService` 解码为字节 → `RuntimeRequest.attachments` → `ChatService` 组装 text + `Part.fromBytes`（文本类附件转 text part）；旧链路 `/chat_stream` 同步支持；前端上传支持图片（4MB 上限，缩略图回显、原图只在发送时使用），用户气泡回显图片/附件。**引用体验**：成果卡片 hover 出现「引用 / 备注」；备注可编辑并随会话落盘；对话区选中文字弹出「引用这句」；用户消息气泡展示引用卡片（画布/文本）；画布引用在添加时锁定 XML，不再随预览切换漂移；只带引用/附件也能发送 | 继续 P5 / 浏览器回归 | `tsc` 通过、eslint 0 error；`KernelIntegrationTest` 15/15（新增附件持久化→运行时、删除级联）；domain 102 + trigger 27 全绿；`JwtServiceTest` 9、`PlatformControllerIdentityTest` 7 |
| 2026-12-09 | 回答重复修复 | **问题**：用户上传图片提问后，回答整段重复（如「…私有知识。…私有知识。」）。**根因**：内核链路 `kernel.ts` 的 `text.delta` 把 ADK 流式适配器的 `partial=true` 增量与收尾的 `partial=false` 聚合全文都拼进同一 `textBuffers` 缓冲，`finalizeAnswer` 取到的就是「增量 + 全文」两遍；旧链路 `/chat_stream` 已有 `sawPartialByAuthor` 去重，内核链路缺这一层。**修复**：`text.delta` 先判 `payload.partial`——有 `partial=true` 增量时忽略 `partial=false` 聚合事件（只当落库副本），仅在完全没有增量（个别模型只回聚合）时用聚合文本兜底；`text.thought` 同样加守卫（`partial=false` 且已有思考增量时忽略），否则「思考过程」也会整段重复；绘图/审查 JSON、analyst 内部推理、router 正文等既有过滤不变。**验证**：用 DB 里真实记录的 run 事件回放新逻辑，文本问答 / 图片问答 / 带绘图 run 的 `doubled?` 全部为 false，正文只出现一次；`tsc --noEmit` 通过、eslint 0 error | 继续 P5 / 浏览器回归 | 真实事件回放（`8d4ed8d7` 纯文本、`aa9bfcdb` 图片、`a5c50167`/`c020a107`/`2cac8684` 绘图）均不再重复；图片多模态端到端实测：`red.png` → `turn.attachments_json` → 模型正确回答「纯红色实心正方形」（RGB 178,10,10），证明图片字节确实到达模型；追问轮次（先传图、再问形状）模型仍能读回上一轮图片上下文；后端 `mvn -o test` 全绿（domain 102 / trigger 27 / architecture） |
| 2026-12-09 | 内核链路 500 修复 | **问题**：切到内核链路后 `POST /api/v1/kernel/conversations` 直接 500，`Data too long for column 'workspace_id'`。**根因**：设备级游客 `workspaceId = ws_guest_<deviceId>` 共 41 字符（`ws_`3 + `guest_`6 + 32 位 deviceId），而 V1 定义的 `workspace_id` 是 `VARCHAR(36)`；且 `IWorkspaceDao.insertIfAbsent` 用 `INSERT IGNORE`，MySQL 会把「列超长」降级成 warning 并**截断写入**，留下 id 被截断的孤儿 workspace 行——下次 `findById(full41)` 仍查不到，反复 insert 被主键 IGNORE，`conversation` 插入时硬报错，形成永久 500。**修复**：① `V7__widen_workspace_id.sql` 把 10 张表的 `workspace_id` + `workspace.id` 统一加宽到 `VARCHAR(64)`；② `insertIfAbsent` 改 `INSERT ... ON DUPLICATE KEY UPDATE id = id`，只吞主键冲突、不吞长度错误；③ `AuthUser.guest(deviceId)` 对超长 deviceId 做 SHA-256 归一化（>48 字符取摘要），防止客户端伪造长值撑爆列。**数据清理**：删掉被截断的 `ws_guest_85147840b7864863bcd7699a3bf` 孤儿行（无真实会话受影响） | 继续 P5 / 浏览器回归 | `JwtServiceTest` 12/12（新增超长 deviceId、归一化确定性、32 位 deviceId 不被打散 3 例）；`mvn -o test` 全绿（domain 102 / trigger 30 / architecture）；本地实测 `POST /kernel/conversations` 返回 200，`workspace_id` 41 字符完整落库不再截断 |

### 5.4 阻塞记录

| 日期 | 任务 | 原因 | 解决方案 | 状态 |
|---|---|---|---|---|
| 2026-12-07 | 第六轮回归：知识问答整轮丢回答 | 旧链路「补发回答」只收集 `agent_analyst` 的输出；实测「你知道 Springcloud 吗？」时模型没遵守输出契约——analyst 输出纯文本回答（无 chat JSON 标记），reviewer 才包 `{"type":"chat",...}`。`designNotes`（analyst 纯文本）→ `extractChatAnswerLenient` 返回 null → 不补发；reviewer 的 chat JSON 根本没被收集 → 前端判定「本轮未收到有效响应」（DB `adk_events` 964 证实 reviewer 有完整回答，1081 字符） | ① 按 author 分别收集全部输出（`textByAuthor` + `authorOrder`）；② done 时从后往前（reviewer → drawer → analyst）找 chat JSON，与内核链路 `DrawioRuntime.findChatAnswer` 同策略；③ 兜底：本轮没画图且没有任何 chat JSON 时，把最后一个 agent 的纯文本补发（画图轮 `finalDrawioXml` 非空不会走到，纯文本以 `{`/`<` 开头的内部分析不补发）；④ `ChatAnswerLenientTest` 补回归用例（analyst 纯文本 + reviewer chat JSON 组合） | 已修复，待用户重启后端浏览器回归；`ChatAnswerLenientTest` 7/7，trigger 编译通过 |

---

## 6. 一致性保障机制

> 这一章回答：「怎么保证后面的实现和现在的设计始终一样？」

### 6.1 三道防线

| 防线 | 机制 | 触发时机 | 作用 |
|---|---|---|---|
| **第一道：文档** | 八条不变量 + ADR | 每次设计/评审 | 事前约束 |
| **第二道：测试** | ArchUnit + 集成测试 | 每次提交 / CI | 事中拦截 |
| **第三道：Gate** | 每阶段验收清单 | 阶段结束 | 事后校验 |

### 6.2 决策变更流程

任何与第 2 章冲突的想法，**不允许直接写代码**，必须走：

```
1. 写 ADR 提案（背景 / 新决策 / 影响 / 迁移成本）
2. 更新本文件第 2 章 + 相关任务
3. 自评审：是否违反其他不变量？
4. 若通过 → 标记旧 ADR 为「被取代」→ 再实施
5. 若否决 → 记录在 ADR 的「替代方案」里，避免重复讨论
```

### 6.3 每阶段 Gate 的固定动作

阶段结束前，逐条执行：

1. **不变量检查**：INV-01 ~ INV-08 逐条确认。
2. **ADR 检查**：本阶段涉及的 ADR 是否都落地？有没有新决策没登记？
3. **文档检查**：新增/变更的接口、表、事件是否写进文档？
4. **回归检查**：上一个阶段的功能是否仍然正常？
5. **进度更新**：更新第 5 章，写清「完成了什么 / 没完成什么 / 为什么」。

### 6.4 每周固定节奏

| 时间 | 动作 |
|---|---|
| 周一 15 分钟 | 回看第 2 章不变量 + 本周任务 |
| 周三 | 检查是否有偏离设计的实现，及时纠正 |
| 周五 30 分钟 | 更新进度看板 + 写周报 + 规划下周 |

### 6.5 防止「抽象跑偏」的具体规则

- **只有被两个场景用到，或明确知道第二个场景会用，才允许进内核。**
- **DrawIO 特有的概念（DiagramGraph、mxCell、泳道）一律留在 `packs/drawio`。**
- **内核命名禁止出现业务词**：不能有 `drawio`、`ppt`、`diagram`。
- **每次抽内核，先写「如果现在加第三个场景，需要改哪里」的推演。**
- **Phase 6 的内核 diff 必须为 0**，否则视为抽象失败，回到 P5 修正。

---

## 7. 风险登记

| ID | 风险 | 概率 | 影响 | 应对 |
|---|---|---|---|---|
| R1 | ADK 升级破坏 adapter | 中 | 高 | adapter 隔离 + 升级前跑 smoke test |
| R2 | 新旧表双写不一致 | 中 | 高 | 双写 + 对账任务 + 可回滚开关 |
| R3 | 前端改造超预期 | 高 | 中 | `useRunStream` 适配层先行；分两次上线 |
| R4 | 评测集不足，质量无法量化 | 中 | 中 | 从真实失败案例收集；先 20 条再扩 |
| R5 | 范围蔓延（想先做框架） | 高 | 高 | 严格执行「先 DrawIO 后抽象」；P5 前不碰通用化 |
| R6 | 时间碎片化，长期停摆 | 高 | 中 | 每阶段有明确 Gate，小步交付；先做 P0/P1 |
| R7 | 过度抽象，内核背太多 | 中 | 高 | 两场景规则 + Phase 6 零改动验收 |
| R8 | 多租户改造遗漏 | 中 | 高 | 建表即带 `workspace_id`；拦截器 + 单测 |
| R9 | SSE 在网关被缓冲 | 中 | 中 | `X-Accel-Buffering: no` + heartbeat + 部署文档 |
| R10 | 密钥轮换影响线上 | 低 | 高 | 灰度 + 双 Key 过渡 |

---

## 8. 里程碑验收清单（汇总）

> 用于向自己/他人证明「真的到了这个阶段」。

### M1：安全可用（P1 结束）

- [ ] 真鉴权
- [ ] 归属校验
- [ ] 无明文密钥
- [ ] SSRF/XSS 修复
- [ ] 安全回归用例

### M2：内核可跑（P2 结束）

- [ ] 五张核心表
- [ ] 事件日志 + 续传
- [ ] Artifact 存储 + 版本
- [ ] FakeRuntime 端到端

### M3：DrawIO 生产级（P4 结束）

- [x] 新内核承载 DrawIO（P3 全量切换，灰度开关可回退）
- [x] 服务端权威图模型（语义协议 + Validator + 布局 + XML 生成）
- [x] 评测基线（20 条评测集，合法率 100% / 重叠率 0% / P95 1ms）
- [x] 可观测（RunTracer + OTel spans；RunMetrics 成本/延迟投影；ErrorCode 稳定错误码）

### M4：框架成形（P6 结束）

- [ ] Scenario Pack 契约
- [ ] 两个场景共用内核
- [ ] 内核零业务词

### M5：可对外（P7 结束）

- [ ] 新场景 1 天跑通
- [ ] 文档齐全
- [ ] 协议冻结
- [ ] 发布流程

---

## 9. 下一步（立即可执行）

P0 ~ P4 与 P4.5 已完成（含浏览器回归），接下来按顺序做：

1. **P5-01**：识别 DrawIO 特有点，列出「哪些必须留在 pack」。
2. **P5-02**：定义 `ScenarioPack` 接口（按 ADR-012 的拓扑无关约束）。
3. **P5-05 ~ P5-06**：Memory L3 空实现 + `PolicyService` 简版 RBAC。

> P4.5 回归已通过，分诊路由的问答路径与绘图基线都可信，
> P5 抽内核的「DrawIO 行为不变」有了基线保障。
