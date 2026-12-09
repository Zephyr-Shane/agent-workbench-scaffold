# ADR-011: Run 启动幂等与启动权

- 状态：已定
- 日期：2026-12-05
- 阶段：P4（P3 Gate 遗留门禁）
- 关联：INV-02 / INV-07 / 任务 P4 入口门禁
- 取代：无

## 背景

`RunService.start` 是同步执行入口：它消费 `RuntimeRequest`、驱动 `AgentRuntime`、
把每个 `RuntimeEvent` 写进事件日志，最后把 run 置为 SUCCEEDED/FAILED。

P3 前端采用「先订阅 SSE，再 fire-and-forget 调用 `POST /runs/{id}/start`」的模式。
一旦出现下列任一情况，同一个 run 会被启动多次：

1. 用户网络抖动导致浏览器重试 POST；
2. 网关 / 负载均衡重放请求；
3. 页面刷新后前端补发 start（当前不会，但属于合理未来行为）；
4. 多实例部署时两个实例同时收到同一请求。

后果是同一个 turn 被两个线程同时推进：`last_seq` 交错自增、事件顺序错乱、
`artifact` 因 `(conversation_id, type, version)` 唯一键冲突而失败，
最坏情况是上游模型被调用两次，产生两倍成本。

## 决策

在 `run` 表增加 `start_claimed_at`，用一条带条件的 `UPDATE` 实现启动权抢占：

```sql
UPDATE run SET start_claimed_at = :now
WHERE workspace_id = :ws AND id = :id AND status = 'RUNNING'
  AND (start_claimed_at IS NULL OR start_claimed_at < :staleBefore)
```

- 返回 1：本次请求获得执行权，继续执行。
- 返回 0：已有请求在执行（或 run 已终态），直接返回当前 run 快照，不产生任何副作用。

`staleBefore = now - 10min`：进程崩溃残留的启动权会过期，允许人工重试，
不会让 run 永久卡在「有人占着但没人跑」的状态。

启动过程中如果发现 turn/runtime 缺失，先 `releaseStart` 再写失败事件，
保证失败路径也能被重试。

## 理由

- **数据库是唯一仲裁者**：不引入 Redis/分布式锁，避免多一个必须高可用的组件。
- **幂等语义清晰**：不是「排队执行」，而是「只有一次真正执行」，符合 Run 的终态模型。
- **可观测**：`start_claimed_at` 是普通列，排查时能直接看到谁在什么时候抢到。
- **与 INV-02 一致**：事件日志仍是唯一真相，启动权只是执行前的准入控制，不改变事件语义。

## 后果

### 正面

- 同一 turn 无论被 start 多少次，事件与产物都只产生一份。
- 前端可以安全重试 `start`，不需要自己做去重。
- 多实例部署时不需要额外的调度协调。

### 负面 / 代价

- 启动权有 10 分钟 TTL；如果单次 run 真的超过 10 分钟，理论上会被第二次 start 抢占。
  当前 P4 会用 `RunBudget` 把单次 run 限制在分钟级，因此可接受。
- `start` 语义从「总是执行」变成「最多执行一次」，调用方不能依赖「调用即重跑」。
  需要重跑必须新建 turn。

### 迁移成本

- 新增 Flyway `V2__run_start_claim.sql`，只加列，不破坏旧数据。
- 旧数据 `start_claimed_at` 为 NULL，行为与之前一致。

## 替代方案

| 方案 | 优点 | 缺点 | 为什么没选 |
|---|---|---|---|
| 分布式锁（Redis） | 语义直观 | 多一个组件；锁超时与 GC 复杂 | 当前单库足够 |
| `status: RUNNING -> STARTING` 状态机 | 复用现有状态字段 | 需要新增状态与迁移；终态判断要改多处 | 改动面更大 |
| 应用内 `ConcurrentHashMap` 去重 | 零成本 | 多实例失效；重启失效 | 不满足部署形态 |
| 让前端保证只调一次 | 不改后端 | 网关重放、刷新等场景无法覆盖 | 不可靠 |

## 验证方式

- `KernelIntegrationTest.concurrentStartOnlyExecutesOnce`：重复 start 不新增事件与产物。
- `KernelIntegrationTest.claimStartIsExclusiveWhileRunning`：执行中不可重复抢占；过期后可重抢。
- 本地 curl：并发 4 次 `POST /runs/{id}/start`，最终事件数 13、产物 1 份。
- Gate 4 前置门禁之一。

## 备注

- 代码：`RunService.start`、`RunRepository.claimStart`、`IRunDao.claimStart`。
- 迁移：`agent-workbench-scaffold-app/src/main/resources/db/migration/V2__run_start_claim.sql`。
