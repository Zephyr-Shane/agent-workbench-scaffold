# 用 IDEA 启动后端（等价于 ./scripts/dev-backend.sh）

`scripts/dev-backend.sh` 做的事只有两件：

1. `source agent-workbench-scaffold-app/.env.local`，把密钥导成环境变量；
2. `cd 仓库根目录` 后跑 `mvn -pl agent-workbench-scaffold-app spring-boot:run`。

IDEA 里只要把「环境变量」和「工作目录」对上，行为完全一致。

---

## 方式 A（推荐）：直接用已经写好的 Run Configuration

文件已经放在：

```
.idea/runConfigurations/Application__dev_.xml
```

打开 IDEA 后，右上角运行配置下拉里会出现 **`Application (dev)`**，直接点绿色三角即可，
不用手敲任何东西。

> 如果下拉里没出现：`File → Reload All from Disk`，或 `File → Invalidate Caches` 一次。
> 该文件已按 IDEA 的 `ProjectRunConfigurationManager` 格式写好（Spring Boot 类型、
> module = `agent-workbench-scaffold-app`、主类 = `cn.szenith.ai.Application`、
> 工作目录 = 仓库根目录）。

---

## 方式 B：手动新建 Run Configuration

1. `Run → Edit Configurations… → + → Spring Boot`
2. 填三项：

| 项 | 值 |
|---|---|
| Name | `Application (dev)` |
| Main class | `cn.szenith.ai.Application` |
| Module / classpath | `agent-workbench-scaffold-app` |
| Working directory | 仓库根目录（`agent-workbench-scaffold`，即 `$PROJECT_DIR$`） |

3. 展开 **Environment variables**，粘贴下面这一整行（分号分隔，IDEA 会自动拆成多条）：

> ⚠️ 本文档只保留 `REPLACE_ME` 占位符，禁止把真实密钥写进仓库；粘贴前请替换为你本地的值。

```
SPRING_PROFILES_ACTIVE=dev;DB_USERNAME=root;DB_PASSWORD=REPLACE_ME;JWT_SECRET=REPLACE_ME_64_HEX;DRAWIO_AI_BASE_URL=http://127.0.0.1:8777/v1/;DRAWIO_AI_MODEL=agnes-3.0-flash;DRAWIO_AI_API_KEY=REPLACE_ME;PPT_AI_API_KEY=REPLACE_ME;TEST_AI_API_KEY=REPLACE_ME;DEMO_AI_API_KEY=REPLACE_ME;ONLY_ONE_AI_API_KEY=REPLACE_ME;PARALLEL_AI_API_KEY=REPLACE_ME;BAIDU_MCP_API_KEY=REPLACE_ME;BAIDU_MCP_AK=REPLACE_ME
```

---

## 为什么是这些变量

| 变量 | 必要性 | 来源 / 默认值 |
|---|---|---|
| `DB_PASSWORD` | **必填**，缺失启动即失败 | `.env.local` |
| `DRAWIO_AI_API_KEY` | **必填**（`agent-draw-io.yml` 无默认值） | `.env.local` |
| `DB_USERNAME` | 有默认 `root`，但显式写上更稳 | `.env.local` |
| `JWT_SECRET` | 有 dev 默认值，写上可避免重启后 token 失效 | `.env.local` |
| `DRAWIO_AI_BASE_URL` | 有默认 `http://127.0.0.1:8777/v1/`，显式写上避免歧义 | `agent-draw-io.yml` |
| `DRAWIO_AI_MODEL` | 有默认 `agnes-3.0-flash` | `agent-draw-io.yml` |
| `BAIDU_MCP_API_KEY` / `BAIDU_MCP_AK` | 搜索 MCP 用，缺失只是搜索工具不可用 | `.env.local` |
| `PPT_/TEST_/DEMO_/ONLY_ONE_/PARALLEL_AI_API_KEY` | 这些 agent yml 目前 **未在 dev 里加载**，写了也无害，方便以后启用 | `.env.local` |

不需要设置的（dev 已有合理默认）：

- `SPRING_PROFILES_ACTIVE`（默认就是 `dev`，写上只是显式化）
- `SERVER_PORT`（默认 `8091`）
- `DB_URL`（`application-dev.yml` 已固定 `127.0.0.1:3306/ai_agent_platform`）
- `NEXT_PUBLIC_*`（那是前端的，跟后端进程无关）

---

## 注意

- **工作目录必须是仓库根目录**。`logback-spring.xml` 和 `PLATFORM_BLOB_DIR` 都用相对路径
  `./data/...`，工作目录错了会把日志/产物写到别处。
- 不要再用 `dev-backend.sh` 和 IDEA 同时起，8091 端口会冲突。
- `.env.local` 与这份 run config 都只在本机有效、都已被 `.gitignore` 忽略，不会提交。
