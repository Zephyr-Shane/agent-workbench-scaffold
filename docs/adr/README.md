# 架构决策记录（ADR）

> 这里记录所有「一旦定了就尽量不改」的架构决策。
> 执行计划见 `docs/architecture/execution-plan.md` 第 2 章。

## 规则

1. 任何与 ADR 冲突的实现，先改 ADR，再改代码。
2. ADR 不删除，只标记「被 ADR-00X 取代」。
3. 每个 ADR 必须写清楚「验证方式」，否则视为未完成。
4. 新增 ADR 从 `0000-template.md` 复制。

## 索引

| ADR | 标题 | 状态 | 阶段 |
|---|---|---|---|
| [ADR-001](ADR-001-truth-source.md) | 事件日志是唯一真相 | 已定 | P2 |
| [ADR-002](ADR-002-runtime-boundary.md) | 运行时边界与 AgentRuntime SPI | 已定 | P3 |
| [ADR-003](ADR-003-event-protocol.md) | 平台事件协议 | 已定 | P2/P3 |
| [ADR-004](ADR-004-artifact-model.md) | 资产模型：CAS + 元数据 + 版本 | 已定 | P2 |
| [ADR-005](ADR-005-multi-tenancy.md) | 多租户与 workspace_id | 已定 | P1/P2 |
| [ADR-006](ADR-006-observability.md) | 可观测性：OTel + GenAI semconv | 已定 | P2/P4 |
| [ADR-007](ADR-007-memory-layers.md) | 记忆分层 L0-L4 | 已定 | P4/P5 |
| [ADR-008](ADR-008-run-budget.md) | Run 预算与配额 | 已定 | P4 |
| [ADR-009](ADR-009-policy.md) | 权限模型：PolicyService + 能力声明 | 已定 | P1/P5 |
| [ADR-010](ADR-010-scenario-pack.md) | 场景包契约 ScenarioPack | 已定 | P5/P6 |
| [ADR-011](ADR-011-run-start-idempotency.md) | Run 启动幂等与启动权 | 已定 | P4 |
| [ADR-012](ADR-012-triage-router.md) | 入口分诊（Triage Router） | 已定 | P4.5 |

## 与不变量的关系

| 不变量 | 相关 ADR |
|---|---|
| INV-01 内核不依赖引擎 | ADR-002 |
| INV-02 事件日志是真相 | ADR-001、ADR-003 |
| INV-03 全表 workspace_id | ADR-005 |
| INV-04 身份从 token 推导 | ADR-005、ADR-009 |
| INV-05 内容与元数据分离 | ADR-004 |
| INV-06 产物必须过 Validator | ADR-004、ADR-010 |
| INV-07 Run 有界可恢复 | ADR-001、ADR-008 |
| INV-08 新增场景不改内核 | ADR-002、ADR-010 |
| INV-07 Run 有界可恢复 | ADR-001、ADR-008、ADR-011 |
