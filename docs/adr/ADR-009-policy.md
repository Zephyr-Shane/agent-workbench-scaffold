# ADR-009: 权限模型：PolicyService + 能力声明

- 状态：已定
- 日期：2026-12-05
- 阶段：P1/P5
- 关联：INV-03、INV-04、任务 P1-05~P1-07/P5-06
- 取代：无

## 背景

当前没有真正的鉴权：cookie 未签名、`userId` 由前端传、查询不带归属条件。未来作为开源框架，还需要让场景包声明自己需要的能力。

## 决策

分两层：

### 1. 身份与归属（P1）

- JWT 或服务端 Session，`userId/workspaceId` 从 token 推导。
- 所有资源查询强制带 `workspace_id`。
- 越权返回 404（不泄露资源是否存在）。

### 2. 能力声明（P5）

`pack.yaml` 声明能力，用户/管理员授权：

```yaml
capabilities:
  - artifact:write
  - network:outbound
  - model:custom
```

平台提供：

```java
public interface PolicyService {
    boolean can(Actor actor, String action, Resource resource);
}
```

- 当前实现：简版 RBAC + 归属校验。
- 不引入 OPA / Cedar。

## 理由

- 开源框架阶段，能力声明比复杂策略引擎更易用。
- 先解决「谁能访问什么」，再谈细粒度策略。
- 避免过早引入运维复杂度。

## 后果

### 正面

- 安全边界清晰。
- 场景包可以声明最小权限。
- 未来接 OPA 只需替换 `PolicyService` 实现。

### 负面 / 代价

- 能力模型需要设计好，否则后期要改。
- 简版 RBAC 可能不够灵活。

## 替代方案

| 方案 | 优点 | 缺点 |
|---|---|---|
| 只做归属校验 | 简单 | 无法表达能力 |
| OPA / Cedar | 强大 | 过重 |
| PolicyService + 能力声明 | 平衡 | 需要维护模型 |

## 验证方式

- 越权集成测试全绿。
- pack 声明未授权能力时启动/调用被拒。
- 安全回归用例纳入 CI。

## 备注

身份认证在 P1 完成；能力声明在 P5 随 ScenarioPack 一起落地。
