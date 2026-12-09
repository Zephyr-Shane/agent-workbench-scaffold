# ADR-002: 运行时边界与 AgentRuntime SPI

- 状态：已定
- 日期：2026-12-05
- 阶段：P3
- 关联：INV-01、INV-08、任务 P3-01/P3-02
- 取代：无

## 背景

当前 `domain` 模块有 15 个文件直接依赖 `com.google.adk.*`，`ChatService`、`RunnerNode`、`MySQLSessionService` 都与 ADK 内部模型耦合。升级 ADK 或更换引擎时，平台代码要跟着改。

## 决策

平台内核只依赖 `AgentRuntime` 接口，ADK 通过 `AdkAgentRuntime` 适配：

```java
public interface AgentRuntime {
    RunHandle start(RunRequest request);
    Flux<AgentEvent> events(String runId);
    void cancel(String runId);
    RunStatus status(String runId);
}
```

- 只有 `adapter/adk` 包可以 import `com.google.adk.*`。
- ADK 的 `Event` 在适配层翻译成平台 `AgentEvent`。
- `MySQLSessionService` 移到 adapter 层，作为运行时持久化实现。

## 理由

- 平台不被单一引擎锁死，保留逃生舱。
- ADK 升级只影响一个包。
- 前端只认平台事件协议，不认 ADK。

## 后果

### 正面

- 引擎可替换（未来可接 LangGraph4j 或自研循环）。
- 平台测试可用 `FakeAgentRuntime`，不依赖真实模型。
- 升级风险收敛。

### 负面 / 代价

- 需要维护一层翻译代码。
- ADK 的新特性需要先在 adapter 暴露，不能直接用。
- 初期会感觉「多了一层」。

### 迁移成本

- P3 新建 adapter 包，逐步迁移现有调用。
- P5 完成 domain 去 ADK 化。

## 替代方案

| 方案 | 优点 | 缺点 | 为什么没选 |
|---|---|---|---|
| 直接用 ADK | 快 | 锁死、升级痛 | 与 INV-01 冲突 |
| 立刻换掉 ADK | 彻底解耦 | 成本高、风险大 | 当前没必要 |
| SPI + 适配层 | 平衡 | 多一层翻译 | ✅ 选中 |

## 验证方式

- ArchUnit：`cn.szenith.ai.domain..` 不得依赖 `com.google.adk..`（P5 后启用）。
- `FakeAgentRuntime` 能跑通完整 turn。
- ADK 升级后只改 adapter 即可通过 smoke test。

## 备注

接口只保留平台真正需要的能力，不追求覆盖 ADK 全部 API。
