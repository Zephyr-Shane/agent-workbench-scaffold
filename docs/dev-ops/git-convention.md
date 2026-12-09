# Git 与协作规范

> 目的：让每次提交都能对应到执行计划里的任务，方便回溯和复盘。
> 关联：`docs/architecture/execution-plan.md`

## 1. 分支模型

| 分支 | 用途 | 生命周期 |
|---|---|---|
| `main` | 可运行、可演示 | 长期 |
| `feat/p<阶段>-<简述>` | 单个阶段/任务 | 合并后删除 |
| `fix/<简述>` | 缺陷修复 | 合并后删除 |
| `docs/<简述>` | 纯文档 | 合并后删除 |

示例：

```
feat/p2-kernel-schema
feat/p3-drawio-runtime
fix/auth-ownership
docs/adr
```

## 2. 提交信息

格式：

```
<type>(<scope>): <subject> [P<阶段>-<任务>]

<body 可选>

<footer 可选>
```

- `type`：`feat` / `fix` / `docs` / `refactor` / `test` / `chore` / `perf`
- `scope`：模块或领域，如 `kernel`、`adk`、`drawio`、`auth`、`ci`
- `subject`：中文或英文均可，不超过 50 字
- `[P?-?]`：**必填**，关联执行计划任务号

示例：

```
feat(kernel): 新增 conversation/turn/run 三张表 [P2-01]

- Flyway V1 初始化
- 所有表带 workspace_id
```

```
fix(auth): 会话查询强制带 workspace_id [P1-07]
```

## 3. 提交前检查

```bash
# 后端
mvn -q -DskipTests compile
mvn -q -pl agent-workbench-scaffold-architecture-test test

# 前端
cd agent-workbench-scaffold-front
npx tsc --noEmit
npm run lint
```

或直接运行：

```bash
./scripts/ci-local.sh
```

## 4. 禁止事项

1. **禁止提交任何真实密钥**：API Key、数据库密码、Token、Cookie。
2. **禁止提交 `.env`、`.env.local`、`.local-config*`、`data/` 下的运行数据**；变量清单见 `docs/dev-ops/env.example`。
3. **禁止在 `domain` 中 import `com.google.adk.*`**（P5 后由 ArchUnit 强制）。
4. **禁止跳过任务编号**：所有业务提交必须带 `[P?-?]`。
5. **禁止直接改 `main`**：至少经过一次自测 / 评审。

## 5. 每日/每周节奏

| 时间 | 动作 |
|---|---|
| 开始任务 | 把执行计划里对应任务改成 🟨，写开始日期 |
| 完成任务 | 更新为 ✅，写完成日期和产出 |
| 周五 | 更新进度看板 + 写周报 |
| 阶段结束 | 执行 Gate 检查，全部通过再进入下一阶段 |

## 6. 回滚原则

- 数据库变更必须配套回滚脚本或向后兼容设计。
- 功能开关优先于直接删除代码。
- 旧链路在新链路验证通过后再下线。

## 7. 提交前密钥扫描（pre-commit）

仓库内置 hook：`scripts/hooks/pre-commit`，提交前扫描暂存区，命中密钥直接阻止提交。

启用（本仓库已配置；新克隆需执行一次）：

```bash
git config core.hooksPath scripts/hooks
```

- 已安装 `gitleaks` 时优先使用 `gitleaks`
- 未安装时使用内置正则兜底
- 推荐安装：`brew install gitleaks`
- 确认为误报时可 `git commit --no-verify` 跳过（慎用）
