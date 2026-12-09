# ADR-003: 平台事件协议

- 状态：已定
- 日期：2026-12-05
- 阶段：P2/P3
- 关联：INV-02、任务 P2-07/P3-03/P3-05
- 取代：无

## 背景

现在前端直接解析 ADK 事件和模型输出的 JSON 行，协议靠 Controller 里的 `author → phase` 硬编码和一堆字符串黑名单维持，新增 Agent 或换引擎就会崩。

## 决策

平台定义自己的事件协议，所有事件统一为：

```json
{
  "protocolVersion": 1,
  "runId": "run_x",
  "seq": 1,
  "type": "text.delta",
  "ts": "2026-12-05T10:00:00Z",
  "payload": {}
}
```

### 事件类型 v1

| type | payload | 说明 |
|---|---|---|
| `run.started` | `{agentId}` | run 开始 |
| `phase.changed` | `{phase}` | 阶段变化 |
| `text.delta` | `{text}` | 文本增量 |
| `tool.called` | `{name, argsHash}` | 工具调用 |
| `tool.result` | `{name, ok, size}` | 工具结果 |
| `artifact.delta` | `{kind, data}` | 产物增量 |
| `artifact.final` | `{artifactId}` | 产物最终 |
| `run.completed` | `{usage}` | 完成 |
| `run.failed` | `{code, message}` | 失败 |
| `run.cancelled` | `{}` | 取消 |

### 约束

- `seq` 从 1 开始，同一 `runId` 内严格递增。
- `(runId, seq)` 幂等，可安全重放。
- 新增字段必须向后兼容；删除字段或改语义必须升 `protocolVersion`。
- 前端只认平台事件，不认 ADK/模型原始格式。

## 理由

- 前后端有稳定契约，换引擎前端零改动。
- 事件可持久化、可续传、可审计。
- 场景包可以扩展事件类型，但必须走版本化。

## 后果

### 正面

- 断线重连、回放、审计都基于同一协议。
- 新增场景不需要改前端主流程。
- 测试可以对事件序列做断言。

### 负面 / 代价

- 需要维护协议文档和兼容性测试。
- 事件类型膨胀时需要治理。

## 替代方案

| 方案 | 优点 | 缺点 |
|---|---|---|
| 直接透传 ADK Event | 省事 | 锁死、前端耦合 |
| 直接透传模型输出 | 简单 | 脆弱、不可控 |
| 平台事件协议 | 稳定、可扩展 | 需要翻译层 |

## 验证方式

- `docs/protocol/events-v1.md` 与实现一致。
- 契约测试：前端类型定义与后端事件字段对齐。
- 重放测试：同一事件流渲染结果一致。
