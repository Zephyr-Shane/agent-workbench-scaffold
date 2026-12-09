# ADR-005: 多租户与 workspace_id

- 状态：已定
- 日期：2026-12-05
- 阶段：P1/P2
- 关联：INV-03、INV-04、任务 P1-07/P2-03
- 取代：无

## 背景

当前所有数据按 `userId` 归属，但 `userId` 由前端传入，后端直接信任。没有租户概念，未来接 B 端或多团队时要改所有表。

## 决策

采用**共享库共享表 + `workspace_id` + `TenantContext`**：

- 所有业务表必须有 `workspace_id`，并建索引。
- `workspace_id` 由服务端从 token/会话推导，不接受前端指定。
- MyBatis 拦截器自动给查询追加 `workspace_id` 条件。
- 写入时由 `TenantContext` 自动填充。

```java
public final class TenantContext {
    private static final ThreadLocal<Tenant> HOLDER = new ThreadLocal<>();
    public static String workspaceId() { ... }
}
```

## 理由

- 加一列的代价近乎为零，后补的代价是改所有 SQL + 数据迁移。
- 共享表实现简单，适合当前阶段。
- 拦截器保证不会漏加条件。

## 后果

### 正面

- 未来接 B 端不需要重构数据模型。
- 越权查询在 DAO 层就被拦住。
- 可以做按 workspace 的配额和统计。

### 负面 / 代价

- 需要维护 `TenantContext` 的传递（异步、SSE、线程池）。
- 拦截器要小心处理 `JOIN` 和复杂 SQL。
- 单租户阶段会有「多余字段」的感觉。

### 迁移成本

- 新表直接带 `workspace_id`。
- 旧表加列 + 回填默认 workspace。

## 替代方案

| 方案 | 优点 | 缺点 | 为什么没选 |
|---|---|---|---|
| 不做租户 | 简单 | 后补极痛 | 用户已确认要预留 |
| schema per tenant | 隔离彻底 | 运维复杂 | 当前规模不需要 |
| DB per tenant | 隔离最强 | 成本高 | 过度设计 |
| 共享表 + workspace_id | 平衡 | 需拦截器 | ✅ 选中 |

## 验证方式

- 集成测试：用户 A 无法查到 workspace B 的数据。
- 拦截器单测：复杂查询也带 `workspace_id`。
- 代码评审：新增表必须含该列。

## 备注

异步线程 / SSE 回调必须显式传递 `TenantContext`，不能依赖 ThreadLocal 自动继承。

## 变更记录

### 2026-12-08：游客身份改为设备级

原先所有游客共享 `guest` / `ws_guest`，同一后端实例上的所有浏览器会看到彼此的会话。现改为**设备级游客**：

- 前端首次登录生成并持久化 `deviceId`（localStorage），随登录请求传给后端。
- 后端 `AuthUser.guest(deviceId)` 生成 `userId = guest_<deviceId>`、`workspaceId = ws_guest_<deviceId>`。
- 无 `deviceId`（旧客户端 / 旧 token）时退回共享 `guest` / `ws_guest`，保持兼容。

后果：同一浏览器刷新/多标签仍共享同一份数据；不同设备天然隔离。旧共享游客桶的数据在前端首次读取时一次性迁移到当前设备桶。

### 2026-12-09：workspace_id 列宽 36 → 64

设备级游客的 `workspaceId = ws_guest_<deviceId>` 共 41 字符，超过 V1 定义的
`VARCHAR(36)`，内核会话创建时报 `Data too long for column 'workspace_id'`（HTTP 500）。

- 新增 `V7__widen_workspace_id.sql`，把所有业务表的 `workspace_id`（及 `workspace.id`）
  统一加宽到 `VARCHAR(64)`，与 `user_id` 对齐。
- `IWorkspaceDao.insertIfAbsent` 由 `INSERT IGNORE` 改为
  `INSERT ... ON DUPLICATE KEY UPDATE id = id`。`INSERT IGNORE` 会把「列超长」
  降级为 warning 并**截断写入**，产生 id 被截断的孤儿行，且下次仍查不到、反复重试。
- `AuthUser.guest(deviceId)` 对超长 `deviceId`（客户端可伪造）做归一化：
  超过 48 字符改用 SHA-256 摘要，保证派生 id 永远落得进 `VARCHAR(64)`。

**经验**：凡是「由客户端输入拼进主键/索引列」的地方，都要么限制输入长度，要么用摘要；
幂等插入不要用 `INSERT IGNORE`，它会静默吞掉长度/精度错误。
