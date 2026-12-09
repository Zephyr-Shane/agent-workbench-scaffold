# 新旧表并存与迁移策略（P2-10）

> 目标：P2 引入内核表时，**不破坏现有 DrawIO/PPT 前端**；迁移可灰度、可回滚。
> 关联：ADR-001（事件日志为唯一真相）、ADR-005（多租户）。

## 1. 当前状态（2026-12-05）

| 层 | 旧实现 | 新内核（P2） |
|---|---|---|
| 会话 | `platform_session` | `conversation` / `turn` / `run` |
| 消息 | `platform_session.messages_json` | `agent_event`（按 `run_id + seq`） |
| 产物 | `platform_session.drawio_xml` / `ppt_json`、`platform_asset` | `artifact` + CAS blob |
| 身份 | `platform_user`（用户名） | `workspace` + `workspace_id`（P1 阶段由 userId 派生） |
| 装配 | `agent-*.yml` + ADK | `agent_definition`（P3 起写入） |

P2 只**新增**表与接口，不修改、不删除旧表；旧前端继续走 `/api/v1/platform/**` 与 `/api/v1/agent/**`。

## 2. 双写边界

P2 阶段**不做在线双写**，避免两套状态机互相污染。边界如下：

1. DrawIO/PPT 前端仍使用旧接口，行为不变。
2. 新内核接口 `/api/v1/kernel/**` 仅供内部验证与 P3 接入使用。
3. 同一笔业务只写一侧；P3 完成 DrawIO Adapter 后，以新内核为主，旧表转为只读归档。
4. 产物内容先写 CAS blob，`artifact` 只存元数据；旧表的大字段不再扩展。

## 3. 迁移步骤（P3 起执行）

1. **影子读取**：新内核按 `conversation_id` 读取；旧会话首次访问时惰性迁移元数据。
2. **回填**：将 `platform_session` 的最近 N 条会话回填为 `conversation` + `turn`，历史消息作为 `agent_event`（`type=legacy.message`）。
3. **切换读**：前端切到 `/api/v1/kernel/**`，旧接口保留一个版本周期。
4. **停止写旧表**：只保留读取与导出。
5. **归档**：确认无回滚需求后再评估删表；P5 前不删。

## 4. 回滚

- 新表全部为新增，旧表未改动，回滚只需把前端开关切回旧接口。
- Flyway 不回滚（生产禁止 `clean`）；如需撤销，使用反向迁移脚本并保留备份。
- 事件与产物均有内容 hash，回填可重复执行（`(run_id, seq)` 与 `content_hash` 天然幂等）。

## 5. 租户边界

- 所有新表带 `workspace_id`，每一条 SQL 都显式携带该条件。
- `TenantContext` 在服务层校验业务入参，防止漏传；跨租户查询返回 `null`，接口统一返回「不存在」而非 403，避免枚举探测。
- P1 的 `workspace_id = ws_<userId>` 是过渡方案；P5 引入真实 workspace 成员关系后替换，不改调用方签名。

## 6. 验收

- [x] 旧前端接口未改动，仍可登录、会话、保存资产
- [x] 新表与旧表并存，Flyway 基线迁移成功
- [x] 新内核端到端跑通（会话 → 轮次 → 运行 → 事件 → 产物）
- [x] 回滚路径明确：关闭新接口即可

## 7. 本地验证记录（2026-12-05）

```text
Flyway: Successfully applied 1 migration to schema `ai_agent_platform`, now at version v1
POST /api/v1/kernel/conversations              -> 0000, workspaceId=ws_guest
POST /api/v1/kernel/conversations/{id}/turns   -> turn.seq=1, run.status=RUNNING
POST /api/v1/kernel/runs/{id}/start            -> status=SUCCEEDED, lastSeq=5
GET  /api/v1/kernel/runs/{id}/events           -> 1 run.started / 2-3 text.delta / 4 artifact.created / 5 run.completed
GET  /api/v1/kernel/conversations/{id}/artifacts -> drawio_xml v1, size=133
GET  /api/v1/kernel/artifacts/{id}/content     -> <mxfile>...</mxfile>
GET  .../events/stream  (Last-Event-ID: 4)     -> 只返回 id:5 run.completed
POST .../cancel 后 start                       -> CANCELLED, 事件仅 1 run.cancelled
guest 读取 user1 的 conversation                -> {"code":"0001","info":"会话不存在"}
无 Cookie 访问 /api/v1/kernel/conversations     -> HTTP 401
```

自动化用例：

- `KernelIntegrationTest`：5 条（运行完成、重放续传、CAS 去重与版本、取消、跨租户）。
- `SafeUrlValidatorTest`：15 条；`JwtServiceTest`：6 条；`PlatformControllerIdentityTest`：5 条。
- `./scripts/ci-local.sh --backend-only` 全绿；前端 `npx tsc --noEmit` 通过。

## 8. P3 前端灰度与验证记录（2026-12-05）

### 8.1 开关

| 开关 | 位置 | 说明 |
|---|---|---|
| `NEXT_PUBLIC_KERNEL_DRAWIO=true` | 构建环境变量 | 全局默认启用内核链路 |
| `localStorage['aw.kernel.drawio'] = '1'` | 浏览器 | 单机灰度，无需重新构建 |
| `platform.drawio.runtime` | 后端配置 | `adk`（默认）/ `fake` / `demo` / `demo-slow` |

未开启开关时前端仍走旧 `/api/v1/agent/chat_stream`，行为与 P2 完全一致；开启后走
`/api/v1/kernel/**`，页面其余逻辑（会话列表、画布、历史面板）不变。

### 8.2 前端链路

1. `kernelApi.ensureConversation`：按 `sessionKey` 在 localStorage 关联 conversationId，
   失效（换账号 / 会话被删）时自动重建并重试一次。
2. `appendTurn` → 立即 `startRun`（不阻塞）→ 同时订阅 `events/stream?fromSeq=1`；
   事件先落库再推送，回放保证不丢帧。
3. `artifact.created` 触发按需拉取 `/artifacts/{id}/content`，再以 `drawio_done` 交给页面。
4. 断线：`Last-Event-ID` + 指数退避续传，累计 30s 放弃；刷新页面时若最近 run 仍为
   `RUNNING` 则自动续传并提示「检测到未完成的运行」。
5. 取消：只有用户点「停止」才调用 `cancelRun`；页面刷新/关闭仅中止读取，不误杀服务端任务。
6. 历史版本：合并旧 `platform_asset` 与内核 `artifact`，列表只取元数据，预览时按需拉内容。

### 8.3 本地验证（`PLATFORM_DRAWIO_RUNTIME=demo` / `demo-slow`）

```text
登录（HttpOnly Cookie）                          -> 0000
POST /kernel/conversations                       -> conversationId
POST /kernel/conversations/{id}/turns            -> turn.seq 递增，run.status=RUNNING
SSE /kernel/runs/{id}/events/stream?fromSeq=1    -> run.started / text.delta×N / artifact.created / run.completed
GET  /kernel/artifacts/{id}/content              -> 标准 <mxfile>，含节点与连线
第二轮 appendTurn                                 -> artifact version=2，parentArtifactId=v1
demo-slow 执行中刷新页面                          -> 自动续传，最终 status=SUCCEEDED lastSeq=13
点「停止」                                        -> status=CANCELLED，事件止于 run.cancelled
历史面板                                          -> v1 / v2 两条，按需加载内容可正常预览
浏览器控制台                                      -> 无报错
```

自动化用例补充：

- `DrawioPipelineTest`：新增「20 个生成样例 100% 可解析」。
- `ScriptedSemanticRuntimeTest`：新增「首帧不等待整个脚本执行完」（防止演示运行时阻塞 SSE）。
- 修复：`SecurityConfig` 放行 `ASYNC`/`ERROR` 内部派发，避免 SSE 结束时二次鉴权导致断流。

## 9. Run 启动幂等（ADR-011，2026-12-05）

- 迁移：`V2__run_start_claim.sql` 为 `run` 增加 `start_claimed_at`，只加列。
- 语义：`POST /runs/{id}/start` 变为幂等；未抢到启动权的请求直接返回当前快照。
- 启动权 10 分钟过期，覆盖进程崩溃残留；失败路径会 `releaseStart` 允许重试。
- 本地并发验证（4 个并行 start）：

```text
resp RUNNING lastSeq 0      <- 未抢到，立即返回
resp SUCCEEDED lastSeq 13   <- 抢到并执行完
resp RUNNING lastSeq 0
resp RUNNING lastSeq 0
final SUCCEEDED lastSeq 13
artifacts 1
events 13 {run.started:1, text.delta:9, usage:1, artifact.created:1, run.completed:1}
```

- 自动化：`KernelIntegrationTest` 新增 2 条（重复 start 不重复执行、启动权互斥与过期）。

## 10. P4 记忆与预算（2026-12-05）

### 10.1 新增迁移

| 版本 | 内容 | 影响 |
|---|---|---|
| `V2__run_start_claim.sql` | `run.start_claimed_at` | 只加列，旧数据为 NULL |
| `V3__conversation_state.sql` | `conversation.state_json` | 只加列，旧会话为 NULL，首次写入时填充 |

两条迁移都只做 `ALTER TABLE ADD COLUMN`，旧前端与旧表完全不受影响。

### 10.2 L2 会话状态的数据流

```text
run 执行
  ├─ artifact.created → 平台补 version/size/nodeCount/edgeCount → 投影进 state.artifacts
  ├─ state.delta      → 场景运行时的结构化增量（DrawIO 上报 graph）→ 投影进 state.graph
  └─ run 结束
下一轮 run
  └─ ConversationStateService.load → ContextBuilder → request.contextBlock → ADK 输入前缀
```

- `conversation.state_json` 是投影，**不是真相**；删掉它可以由事件日志重建（P5 会补重建脚本）。
- 状态损坏时 `ConversationStateService.load` 退化为空状态，不阻塞对话。
- `ConversationState` 刻意不提供 `isEmpty()`：Jackson 会把它当 bean 属性序列化成 `"empty":false`，
  反序列化没有对应 setter，导致整份状态读回失败。判断空状态用 `hasContent()`。

### 10.3 预算

- `platform.run-budget.*` 由触发器层注入 `RunService`，`BudgetedRuntime` 在事件层强制。
- 超限：run `FAILED` + `error_code=BUDGET_EXCEEDED` + `run.failed` 事件。
- 客户端不能覆盖预算；自定义模型配置仍只影响模型地址，不影响预算。

### 10.4 本地验证

```text
# 两轮对话后 conversation.state_json
{"summary":"","facts":{},"pendingTasks":[],
 "artifacts":{"drawio_xml":{"version":2,"size":2152,"nodeCount":4,"edgeCount":4,"summary":"DrawIO 图：4 节点 / 4 连线"}},
 "graph":{"nodes":[{"id":"2","label":"用户发起请求","shape":"ellipse"}, ...],
          "edges":[{"id":"e1","from":"2","to":"3","label":"..."}], "nodeCount":4,"edgeCount":4},
 "lastSeq":13}

# PLATFORM_RUN_BUDGET_MAX_EVENTS=5
start: FAILED BUDGET_EXCEEDED
events 6 {run.started:1, text.delta:4, run.failed:1}
```

前端：连续两轮均正常渲染（4 节点 / 4 连线），历史面板 2 个版本，控制台无报错。
