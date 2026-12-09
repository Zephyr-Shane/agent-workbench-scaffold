# ADR-006: 可观测性：OTel + GenAI semconv

- 状态：已定
- 日期：2026-12-05
- 阶段：P2/P4
- 关联：任务 P4-07/P4-10/P7-10
- 取代：无

## 背景

当前只有零散日志，缺少 requestId/turnId 串联，无法回答「这一轮为什么慢、贵、失败」。

## 决策

采用 **OpenTelemetry + GenAI semantic conventions**：

- 每个 turn 一条 trace，span 层级：

```
agent.run                      (turnId, runId, agentId)
  ├── llm.chat                 (model, input_tokens, output_tokens, latency)
  ├── tool.execute             (tool name, args hash, result size)
  └── artifact.write           (type, size, valid)
```

- 必带属性：`workspaceId`、`conversationId`、`turnId`、`runId`、`agentId`。
- 遵循 `gen_ai.*` 命名（如 `gen_ai.request.model`、`gen_ai.usage.input_tokens`）。
- 本地后端用 Jaeger 或 Phoenix；生产可接任意 OTLP 后端。
- 日志只做辅助，不作为指标来源。

## 理由

- 标准协议，不锁定厂商。
- 前后端可用同一个 `runId` 关联排查。
- 后续接 Langfuse/Phoenix 只是换 exporter。

## 后果

### 正面

- 能定位单轮慢在哪一步。
- 能统计 token 成本和失败率。
- 为评测和告警提供数据。

### 负面 / 代价

- 需要统一埋点，避免各写各的。
- 高基数属性要控制（不要把 prompt 全文当属性）。

## 替代方案

| 方案 | 优点 | 缺点 |
|---|---|---|
| 纯日志 | 简单 | 无法聚合、排查慢 |
| 自研 trace | 可控 | 重复造轮子 |
| OTel + semconv | 标准、可迁移 | 需要学习成本 |

## 验证方式

- 任意 run 能在 trace 中还原完整调用链。
- trace 属性包含四个核心 ID。
- 日志中不出现 Key / 完整 prompt。

## 备注

`gen_ai.*` 语义约定仍在演进，升级时以官方 semconv 版本为准。

## 落地记录（2026-12-05，P4-07 / P4-10）

- **抽象**：domain 层 `RunTracer`（start / attribute / event / error / close），内核不直接依赖 OTel；infrastructure 层 `OtelRunTracer` 用 OTel SDK 实现，trigger 层 `ObservabilityConfiguration` 装配。
- **span 模型**：每 run 一个 `agent.run` span，属性含 `workspaceId/conversationId/turnId/runId/agentId/runtime`；`artifact.created`、`tool.call` 映射为 span event，usage 映射为 `gen_ai.usage.total_tokens`；失败时 `recordException` + `errorCode` 属性。
- **开关**：`platform.observability.enabled`（默认 false），关闭时装配 `RunTracer.NOOP` / `OpenTelemetry.noop()`，零开销；开启后 OTLP/HTTP 导出到 Jaeger/Phoenix。
- **指标投影（P4-10）**：`RunMetrics` 从事件日志聚合 token / 耗时 / 工具调用 / 产物数，不额外建表；`GET /runs/{id}/metrics`、`GET /conversations/{id}/metrics`；前端历史面板按 `turnId` 展示每轮 token 与耗时。
- **验证**：本地真实模型 run `SUCCEEDED`（37641 tokens / 17.9s / 592 事件 / 1 产物）；集成测试覆盖 span 属性、错误码写入、会话级聚合。
