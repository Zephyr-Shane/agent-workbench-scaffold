# ADR-008: Run 预算与配额

- 状态：已定
- 日期：2026-12-05
- 阶段：P4
- 关联：INV-07、任务 P4-08/P5-07
- 取代：无

## 背景

当前一个 run 没有上限：可能无限循环、生成超长 XML、消耗大量 token，用户取消也未必真正终止。

## 决策

在运行时层强制 `RunBudget`：

```java
public record RunBudget(
    int maxTokens,
    Duration maxDuration,
    int maxEvents,
    int maxToolCalls
) {}
```

- 由 `AgentRuntime.start()` 接收，adapter 在每个事件检查。
- 超限即取消 run，发 `run.failed`，错误码 `BUDGET_EXCEEDED`。
- 用户级日配额（`quota_usage`）先记录，不拦截；后续通过 `QuotaService` 启用。

## 理由

- 运行时层最精确，能覆盖所有场景包。
- 先有硬上限，再谈计费。
- 避免「一个坏 prompt 拖垮整个服务」。

## 后果

### 正面

- 成本可控，异常可终止。
- 为配额和计费打基础。
- 用户取消有明确语义。

### 负面 / 代价

- 预算值需要按场景调参。
- 太紧会影响正常长图生成。

## 替代方案

| 方案 | 优点 | 缺点 |
|---|---|---|
| 网关限流 | 统一 | 管不到单次 run |
| 应用层计数 | 灵活 | 容易漏 |
| 运行时 RunBudget | 精确 | 需要 adapter 支持 |

## 验证方式

- 单测：超时 / 超 token / 超事件数都能终止。
- 评测：正常任务不被误杀。
- 监控：`BUDGET_EXCEEDED` 比例可观测。

## 备注

默认值建议：`maxDuration=5min`、`maxEvents=5000`、`maxToolCalls=50`；token 按模型上下文设置。

## 落地记录（2026-12-05）

- `domain/platform/runtime/RunBudget`：四维预算记录类，`UNLIMITED` 表示全不限制。
- `domain/platform/runtime/BudgetedRuntime`：`AgentRuntime` 装饰器，用 `concatMap` 逐事件检查，
  超限即向下游发 `RunBudgetExceededException` 并取消上游；`maxDuration` 另用 `timeout` 兜底
  （防「上游卡住不发射」）。
- 装配：`RunService` 在构造期按 `defaultBudget` 决定是否包装，客户端无法覆盖；
  配置项 `platform.run-budget.*`。
- 错误码：`RunService.errorCodeOf` 沿 cause 链识别，写入 `run.error_code = BUDGET_EXCEEDED`
  与 `run.failed` 事件。
- `BlockingEventStream`：不用 `blockingIterable()`（它先抛错误再取队列，会丢掉超限前已发出的事件），
  改为「先排空队列、再抛终止错误」，并逐条 `request(1)` 保持背压。
- 测试：`BudgetedRuntimeTest` 7 条（放行、不限、超事件/工具/ token/时长、同步源停止转发）；
  `KernelIntegrationTest.budgetExceededFailsRunWithDedicatedErrorCode`；
  本地 `PLATFORM_RUN_BUDGET_MAX_EVENTS=5` 实测 6 事件（1 started + 4 delta + 1 failed）。

