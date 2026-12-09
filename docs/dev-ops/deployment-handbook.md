# Agent Workbench 部署手册（实战版）

> 本文基于一次真实上线过程整理：从本地配置改造、镜像构建推送，到线上 MySQL / Flyway / 游客登录全部跑通。
>
> 目标不是“列命令”，而是把**为什么这样做、遇到问题怎么判断、不同情况怎么处理**讲清楚，方便下一次部署或换人接手时直接复用。

---

## 0. 一页速查

### 0.1 部署模型

```text
本地 Mac / CI                         云服务器
┌─────────────────────┐              ┌──────────────────────────────┐
│ mvn package         │              │ docker compose pull          │
│ docker buildx       │  push 镜像   │ docker compose up -d         │
│ push.sh             │ ───────────> │                              │
└─────────────────────┘              │  frontend :3000              │
                                     │  backend  :8091              │
                                     │  mysql8   :3306（独立容器）  │
                                     │  drawio   :8092（独立编排）  │
                                     └──────────────────────────────┘
```

- `docker-compose-app.yml`：后端 + 前端，随业务发版；
- `docker-compose-drawio.yml`：draw.io，纯静态、几乎不改，单独 `up/down`。

### 0.2 最短路径

```bash
# 1. 本地构建并推送（后端 / 前端各一次）
cd agent-workbench-scaffold
mvn -q clean package -DskipTests
cd agent-workbench-scaffold-app && IMAGE_TAG=2.1 ./build.sh && IMAGE_TAG=2.1 ./push.sh
cd ../agent-workbench-scaffold-front && IMAGE_TAG=2.1 ./build.sh && IMAGE_TAG=2.1 ./push.sh

# 2. 服务器更新 .env 里的 IMAGE_TAG，然后
cd /dev-ops/agent-workbench
docker compose -f docker-compose-app.yml pull
docker compose -f docker-compose-app.yml up -d

# draw.io 单独编排，首次或升级时才动（平时不用管）
docker compose -f docker-compose-drawio.yml up -d

# 3. 验证
docker compose -f docker-compose-app.yml ps
curl -s -i -X POST http://127.0.0.1:8091/api/v1/platform/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin"}' | grep -i set-cookie
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8092/
```

### 0.3 最容易出问题的五个点

| 点 | 一句话 |
|---|---|
| Flyway | V2~V5 是普通 `ALTER TABLE`，DDL 会自动提交，失败后不能无脑删记录 |
| Cookie | HTTP + `Secure` Cookie = 浏览器不保存，登录后任何鉴权请求都会 401 |
| CORS | `FRONTEND_ORIGIN` 必须和浏览器地址**完全一致**，不能带结尾 `/` |
| 数据库 | 只导表结构 ≠ 有数据；游客登录不需要数据，正式账号需要预置 |
| draw.io | `embed.diagrams.net` 国内常不可达，手动微调必须自托管 |

---

## 1. 部署架构与设计决策

### 1.1 组件职责

| 组件 | 职责 | 对外端口 |
|---|---|---|
| `agent-workbench-scaffold-frontend` | Next.js 页面、浏览器交互、运行时配置注入 | `3000` |
| `agent-workbench-scaffold-backend` | Spring Boot API、鉴权、Agent 运行、Flyway 迁移 | `8091` |
| `agent-workbench-scaffold-drawio` | 自托管 draw.io：手动微调编辑器 + 只读预览脚本（独立编排） | `8092` |
| `mysql8` | 业务库 `ai_agent_platform`，独立容器 | `3306`（建议只对内网） |
| `my-network` | 后端 / 前端 / MySQL 的共享 Docker 网络 | - |

> draw.io 容器只提供静态资源，不持久化图表数据；图表 XML 仍由后端保存。
> 它不接业务网络，只对外提供 HTTP，所以单独编排在
> `docker-compose-drawio.yml`，应用升级/回滚不会重启它。

### 1.2 为什么“本地构建 + 服务器只 pull”

- 服务器不需要安装 JDK、Maven、Node，减少环境漂移；
- 构建结果可复现，镜像就是唯一交付物；
- 回滚只需要改 `IMAGE_TAG`，不用在服务器重新编译；
- 避免低配服务器在构建时 OOM 或磁盘打满。

对应脚本：

- `agent-workbench-scaffold-app/build.sh` / `push.sh`
- `agent-workbench-scaffold-front/build.sh` / `push.sh`

### 1.3 为什么 MySQL 独立容器 + 外部网络

`docker-compose-app.yml` 里声明：

```yaml
networks:
  my-network:
    external: true
```

原因：

- MySQL 可能由 DBA、其他 compose 或云数据库单独管理；
- 应用 compose 只负责应用生命周期，不负责数据库生命周期；
- 升级/回滚应用时，不会误删数据库容器或数据卷。

代价：

- 必须保证 `mysql8` 和 backend 在同一个网络；
- `.env` 里的 `DB_URL` 必须用容器名 `mysql8`，不能用 `127.0.0.1`。

### 1.4 为什么配置分三层

```text
application.yml             公共配置 + profile 激活 + 所有 ${ENV:default}
application-dev.yml         本地差异：127.0.0.1、allow-http、非 Secure Cookie
application-prod.yml        生产差异：${DB_URL}、强制 JWT_SECRET、Secure Cookie
环境变量 / CI Secret         密钥与机器差异：数据库密码、模型 Key、JWT_SECRET
```

好处：

- 同一份代码、同一个镜像，通过 `SPRING_PROFILES_ACTIVE=dev|prod` 切换；
- 仓库里不出现真实密钥；
- 环境差异集中，排查时不用在多个文件里找。

### 1.5 为什么前端要“运行时配置”

Next.js 的 `NEXT_PUBLIC_*` 在 `npm run build` 时会被**内联进 JS**，构建完成后再改容器环境变量不会生效。

因此前端镜像启动时由 `entrypoint.sh` 生成 `/env-config.js`：

```js
window.__ENV = {
  NEXT_PUBLIC_API_BASE_URL: "...",
  NEXT_PUBLIC_DRAWIO_VIEWER_URL: "...",
  NEXT_PUBLIC_DRAWIO_EMBED_URL: "...",
  NEXT_PUBLIC_KERNEL_DRAWIO: "false",
};
```

前端读取顺序：

```text
window.__ENV（运行时） -> process.env（构建期） -> 代码默认值
```

这样同一个镜像可以部署到不同域名 / 不同环境，不需要重新构建。

### 1.6 为什么生产不加载 PPT Agent

- PPT 功能当前未完成，首页卡片已隐藏；
- 不加载 `agent-ppt.yml` 就不会要求 `PPT_AI_*` 密钥；
- 减少无用 Bean、模型连接和启动失败面。

需要启用时，在 `application-prod.yml` 的 `spring.config.import` 里加回：

```yaml
- classpath:agent/agent-ppt.yml
```

同时补 `PPT_AI_*` 环境变量。

### 1.7 为什么 Flyway 只向前迁移

Flyway 的模型是“版本只增不减”：

- 应用回滚不等于数据库回滚；
- 破坏性变更（删列、改类型）必须单独写 down migration 或备份恢复；
- 迁移文件一旦执行过，**不要修改内容**，否则 checksum 校验失败。

---

## 2. 环境与前置条件

### 2.1 本地构建机

| 依赖 | 版本建议 | 用途 |
|---|---|---|
| JDK | 17 | 后端编译 |
| Maven | 3.9+ | `mvn package` |
| Node.js | 20 | 前端构建 |
| Docker | 24+ | 镜像构建 |
| Docker Buildx | 随 Docker | Apple Silicon 构建 `linux/amd64` |
| 阿里云镜像仓库账号 | - | `docker login` |

### 2.2 服务器

| 依赖 | 要求 |
|---|---|
| Docker Engine | 24+ |
| Docker Compose | v2（`docker compose`，不是老的 `docker-compose`） |
| 磁盘 | 至少预留镜像 + 日志 + blob 空间 |
| 网络 | 能访问阿里云镜像仓库 |
| 端口 | `3000`、`8091`（或经 Nginx 只暴露 80/443） |

### 2.3 目录约定

```text
/dev-ops/agent-workbench/
├── docker-compose-app.yml
├── .env
├── data/
│   └── blobs/            # 图表产物，必须持久化
└── log/                  # 后端日志
```

---

## 3. 配置体系

### 3.1 文件职责

| 文件 | 作用 | 是否入库 |
|---|---|---|
| `application.yml` | 公共配置、默认 profile、所有占位符 | 是 |
| `application-dev.yml` | 本地数据库、HTTP、localhost CORS | 是 |
| `application-prod.yml` | 生产数据库、Secure Cookie、生产 CORS | 是 |
| `agent-draw-io.yml` | DrawIO 场景包，参数用环境变量占位 | 是 |
| `agent-ppt.yml` | PPT 场景包（生产未加载） | 是 |
| `docs/dev-ops/env.example` | 变量清单与注释 | 是 |
| `.env.local`（本地） | 本地真实密钥 | **否** |
| `.env`（服务器） | 线上真实密钥 | **否** |
| `docker-compose-app.yml` | 生产编排（后端 + 前端） | 是 |
| `docker-compose-drawio.yml` | 自托管 draw.io 独立编排 | 是 |

### 3.2 profile 加载顺序

```text
SPRING_PROFILES_ACTIVE=dev
  -> application.yml
  -> application-dev.yml

SPRING_PROFILES_ACTIVE=prod
  -> application.yml
  -> application-prod.yml
```

同名配置以后加载的 profile 文件为准，环境变量优先级最高。

### 3.3 核心环境变量

#### 运行环境

| 变量 | 必填 | 示例 | 说明 |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | 线上必填 | `prod` | 不填默认 `dev` |
| `SERVER_PORT` | 否 | `8091` | 容器内端口 |

#### 数据库

| 变量 | 必填 | 示例 | 说明 |
|---|---|---|---|
| `DB_URL` | prod 必填 | `jdbc:mysql://mysql8:3306/ai_agent_platform?...` | 生产用容器名 |
| `DB_USERNAME` | 是 | `ai_agent` | 建议专用账号 |
| `DB_PASSWORD` | 是 | `******` | 不要用 root |

JDBC URL 推荐：

```text
jdbc:mysql://mysql8:3306/ai_agent_platform
  ?useUnicode=true
  &characterEncoding=utf8
  &autoReconnect=true
  &zeroDateTimeBehavior=convertToNull
  &serverTimezone=UTC
  &useSSL=false
  &allowPublicKeyRetrieval=true
```

`allowPublicKeyRetrieval=true` 用于 MySQL 8 `caching_sha2_password` + 非 SSL 连接。

#### 鉴权

| 变量 | 必填 | 示例 | 说明 |
|---|---|---|---|
| `JWT_SECRET` | 是 | 32 字节以上随机串 | 缺失或过短启动失败 |
| `JWT_TTL_SECONDS` | 否 | `7200` | Token 有效期 |
| `FRONTEND_ORIGIN` | 是 | `http://1.2.3.4:3000` | CORS 白名单，多个用逗号 |
| `JWT_COOKIE_SECURE` | 否 | `true` / `false` | HTTPS 用 true；HTTP 临时用 false |
| `JWT_COOKIE_SAME_SITE` | 否 | `Lax` / `None` | 跨主域用 None（必须 HTTPS） |

#### 模型 / MCP

| 变量 | 必填 | 说明 |
|---|---|---|
| `DRAWIO_AI_BASE_URL` | 是 | 模型网关地址 |
| `DRAWIO_AI_API_KEY` | 是 | 模型 Key |
| `DRAWIO_AI_MODEL` | 否 | 模型名 |
| `BAIDU_MCP_API_KEY` | 是 | 百度搜索 MCP Key |
| `BAIDU_MCP_BASE_URI` | 否 | MCP 地址 |

#### 前端运行时

| 变量 | 必填 | 示例 |
|---|---|---|
| `NEXT_PUBLIC_API_BASE_URL` | 是 | `http://1.2.3.4:8091/api/v1` |
| `NEXT_PUBLIC_DRAWIO_VIEWER_URL` | 否 | `http://1.2.3.4:8092/js/viewer-static.min.js` |
| `NEXT_PUBLIC_DRAWIO_EMBED_URL` | 否 | `http://1.2.3.4:8092` |
| `NEXT_PUBLIC_KERNEL_DRAWIO` | 否 | `false` |

> 国内网络下 `embed.diagrams.net` / `viewer.diagrams.net` 经常不可达，
> 手动微调会一直空白。生产环境应使用独立编排的自托管 draw.io
> （`docker-compose-drawio.yml`，私有仓库固定版本 `jgraph-drawio:32.8.2`），见 8.14。

### 3.4 密钥管理原则

1. 密钥只来自环境变量 / CI Secret / K8s Secret；
2. `.env`、`.env.local` 权限建议 `600`；
3. 不把密钥写进 `docker-compose-app.yml`；
4. 旧 compose、日志、聊天记录里出现过的 Key 一律视为泄露，建议轮换：
   - `DRAWIO_AI_API_KEY`
   - `BAIDU_MCP_API_KEY`
   - 数据库密码
   - `JWT_SECRET`

### 3.5 本地开发怎么跑

方式一：IDEA Run Configuration -> Environment variables，填入 `.env.example` 里的变量。

方式二：命令行：

```bash
cd agent-workbench-scaffold
# 先准备 agent-workbench-scaffold-app/.env.local
./scripts/dev-backend.sh
```

`dev-backend.sh` 会：

- `source .env.local`；
- 校验 `DB_PASSWORD`、`DRAWIO_AI_API_KEY`；
- 支持 `SKIP_INSTALL=1`；
- 执行 `mvn -pl agent-workbench-scaffold-app spring-boot:run`。

---

## 4. 镜像构建与推送

### 4.1 后端

```bash
cd agent-workbench-scaffold
mvn -q clean package -DskipTests

cd agent-workbench-scaffold-app
IMAGE_TAG=2.1 ./build.sh
IMAGE_TAG=2.1 ./push.sh
```

等价于：

```bash
docker buildx build --platform linux/amd64 \
  --provenance=false --sbom=false \
  --load -t shenzhien/agent-workbench-scaffold-backend:2.1 .

docker tag shenzhien/agent-workbench-scaffold-backend:2.1 \
  crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com/shenzhien/agent-workbench-scaffold-backend:2.1

docker push crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com/shenzhien/agent-workbench-scaffold-backend:2.1
```

### 4.2 前端

```bash
cd agent-workbench-scaffold-front
IMAGE_TAG=2.1 ./build.sh
IMAGE_TAG=2.1 ./push.sh
```

注意：

- 前端镜像构建时的 `NEXT_PUBLIC_API_BASE_URL` 只是兜底；
- 真正生效的是容器启动时 `entrypoint.sh` 写入的 `/env-config.js`；
- 所以换域名不需要重新构建前端镜像。

### 4.3 Apple Silicon 构建 `linux/amd64`

服务器通常是 x86_64，本地 Mac 可能是 ARM。脚本默认：

```bash
PLATFORMS=linux/amd64
```

如果服务器是 ARM，改为：

```bash
PLATFORMS=linux/arm64 ./build.sh
```

### 4.4 Tag 策略

建议：

```text
2.0        当前线上稳定版
2.1        本次发布
2.1-rc1    预发布
```

不要用 `latest` 作为生产回滚依据，回滚时无法确定具体版本。

### 4.5 构建后本地验证

```bash
# 后端
java -jar agent-workbench-scaffold-app/target/agent-workbench-scaffold-backend.jar

# 前端
cd agent-workbench-scaffold-front && npm run build
```

---

## 5. 服务器首次部署

### 5.1 创建目录

```bash
mkdir -p /dev-ops/agent-workbench/{data/blobs,log}
cd /dev-ops/agent-workbench
```

### 5.2 创建网络并确认 MySQL

```bash
docker network create my-network 2>/dev/null || true
docker network inspect my-network --format '{{range .Containers}}{{.Name}} {{end}}'
```

确认 `mysql8` 在 `my-network`：

```bash
docker inspect mysql8 \
  --format '{{range $k,$v := .NetworkSettings.Networks}}{{$k}}{{"\n"}}{{end}}'
```

如果不在：

```bash
docker network connect my-network mysql8
```

### 5.3 初始化数据库

有两类表：

| 来源 | 内容 |
|---|---|
| Flyway `V1~V5` | 内核表：`conversation`、`run`、`artifact` 等 |
| `docs/dev-ops/mysql/sql/platform.sql` | 平台表：`platform_user`、`platform_session`、`platform_asset`、`adk_*` |

推荐顺序：

1. 先启动后端，让 Flyway 执行 `V1~V5`；
2. 再执行 `platform.sql` 补齐平台表和预置账号。

```bash
docker exec -i -e MYSQL_PWD='你的root密码' mysql8 \
  mysql -uroot ai_agent_platform \
  < docs/dev-ops/mysql/sql/platform.sql
```

> `platform.sql` 使用 `CREATE TABLE IF NOT EXISTS` + `INSERT IGNORE`，可重复执行。
>
> MySQL 容器只有在**首次初始化空数据目录**时才会自动执行
> `/docker-entrypoint-initdb.d`；已有数据卷时不会重跑，必须手动执行。

### 5.4 编写 `.env`

```bash
cat > .env <<'EOF'
SPRING_PROFILES_ACTIVE=prod
IMAGE_TAG=2.1

DB_URL=jdbc:mysql://mysql8:3306/ai_agent_platform?useUnicode=true&characterEncoding=utf8&autoReconnect=true&zeroDateTimeBehavior=convertToNull&serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true
DB_USERNAME=ai_agent
DB_PASSWORD=******

JWT_SECRET=******（>=32字节随机串）
FRONTEND_ORIGIN=http://1.2.3.4:3000
JWT_COOKIE_SECURE=false
JWT_COOKIE_SAME_SITE=Lax

DRAWIO_AI_BASE_URL=https://your-model-gateway
DRAWIO_AI_API_KEY=******
DRAWIO_AI_MODEL=gpt-4.1
BAIDU_MCP_API_KEY=******
BAIDU_MCP_BASE_URI=http://appbuilder.baidu.com/v2/ai_search/mcp/

NEXT_PUBLIC_API_BASE_URL=http://1.2.3.4:8091/api/v1
NEXT_PUBLIC_DRAWIO_EMBED_URL=http://1.2.3.4:8092
NEXT_PUBLIC_DRAWIO_VIEWER_URL=http://1.2.3.4:8092/js/viewer-static.min.js
NEXT_PUBLIC_KERNEL_DRAWIO=false

DRAWIO_IMAGE=crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com/shenzhien/jgraph-drawio:32.8.2
DRAWIO_PORT=8092
EOF

chmod 600 .env
```

### 5.5 启动

```bash
docker compose -f docker-compose-app.yml pull
docker compose -f docker-compose-app.yml up -d
docker compose -f docker-compose-app.yml ps
```

正常应有三个容器（draw.io 单独一个 compose）：

```text
# docker compose -f docker-compose-app.yml ps
agent-workbench-scaffold-backend     Up
agent-workbench-scaffold-frontend    Up

# docker compose -f docker-compose-drawio.yml ps
agent-workbench-scaffold-drawio      Up
```

> draw.io 只提供静态编辑器/查看器，不存数据，重启无影响，也不参与业务网络。
> 如果暂时不用自托管，可跳过 drawio compose，只启动应用两个服务，见 8.14。

### 5.6 验证

```bash
# 1. 后端日志
docker compose -f docker-compose-app.yml logs -f --tail=200 agent-workbench-scaffold-backend

# 2. 登录接口
curl -s -i -X POST http://127.0.0.1:8091/api/v1/platform/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin"}' | grep -i set-cookie

# 3. 前端
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:3000

# 4. 自托管 draw.io（编辑器 + 只读查看器脚本）
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8092/
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8092/js/viewer-static.min.js
```

正常结果：

- 后端日志出现 `Started Application`；
- 登录返回 `HTTP/1.1 200`；
- `Set-Cookie: ai_session=...; HttpOnly; SameSite=Lax`；
- HTTP 临时访问时 **没有 `Secure`**。

### 5.7 推荐：Nginx 同源 + HTTPS

临时方案是 `前端 :3000 + 后端 :8091` 直接暴露。正式环境建议：

```text
https://your-domain.com/       -> frontend:3000
https://your-domain.com/api/   -> backend:8091
https://drawio.your-domain.com -> drawio:8092
```

```nginx
server {
    listen 443 ssl;
    server_name your-domain.com;

    location / {
        proxy_pass http://127.0.0.1:3000;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
    }

    location /api/ {
        proxy_pass http://127.0.0.1:8091/api/;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
    }
}

server {
    listen 443 ssl;
    server_name drawio.your-domain.com;

    location / {
        proxy_pass http://127.0.0.1:8092;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
    }
}
```

对应 `.env`：

```bash
NEXT_PUBLIC_API_BASE_URL=https://your-domain.com/api/v1
FRONTEND_ORIGIN=https://your-domain.com
JWT_COOKIE_SECURE=true
JWT_COOKIE_SAME_SITE=Lax
NEXT_PUBLIC_DRAWIO_EMBED_URL=https://drawio.your-domain.com
NEXT_PUBLIC_DRAWIO_VIEWER_URL=https://drawio.your-domain.com/js/viewer-static.min.js
```

好处：

- 前后端同源，没有 CORS 和跨站 Cookie 问题；
- Cookie 可以正常 `Secure`；
- 后端 `8091` 不需要对外开放。

---

## 6. 升级与回滚

### 6.1 升级

```bash
# 1. 本地构建并推送新 tag
IMAGE_TAG=2.2 ./build.sh && IMAGE_TAG=2.2 ./push.sh

# 2. 服务器改 .env
IMAGE_TAG=2.2

# 3. 拉取并滚动
docker compose -f docker-compose-app.yml pull
docker compose -f docker-compose-app.yml up -d
```

### 6.2 回滚

```bash
# 把 .env 里的 IMAGE_TAG 改回上一个版本
IMAGE_TAG=2.1

docker compose -f docker-compose-app.yml pull
docker compose -f docker-compose-app.yml up -d
```

### 6.3 数据库回滚边界

- 应用回滚不会回滚数据库；
- Flyway 迁移是向前兼容的；
- 涉及删列、改类型、数据清洗时，发布前必须备份；
- 需要 down migration 时单独评审，不要依赖应用回滚。

---

## 7. 数据库迁移（Flyway）

### 7.1 版本清单

| 版本 | 文件 | 变更 | 列 |
|---|---|---|---|
| V1 | `V1__platform_kernel.sql` | 内核表 | `CREATE TABLE IF NOT EXISTS` |
| V2 | `V2__run_start_claim.sql` | `run` 增加启动抢占字段 | `run.start_claimed_at` |
| V3 | `V3__conversation_state.sql` | L2 会话状态 | `conversation.state_json` |
| V4 | `V4__artifact_title.sql` | 产物标题 | `artifact.title` |
| V5 | `V5__session_manual_edit.sql` | 手动微调时间戳 | `platform_session.manual_edited_at` |

对应 checksum（仓库当前文件）：

| 版本 | checksum |
|---|---|
| V2 | `846383919` |
| V3 | `-254909174` |
| V4 | `-1159044752` |
| V5 | `804490996` |

### 7.2 为什么会失败

两种典型场景：

**场景 A：执行中断**

- MySQL 的 DDL 会自动提交；
- `ALTER TABLE ... ADD COLUMN` 执行到一半连接断开；
- 列可能已经加上，但 `flyway_schema_history` 里 `success=0`。

**场景 B：已有 schema 初始化**

- 数据库是从已有库 / dump 导入的；
- 列已经存在；
- V1 用 `CREATE TABLE IF NOT EXISTS` 能过；
- V2~V5 是普通 `ALTER TABLE`，报 `Duplicate column name`；
- Flyway 把该版本记为 `success=0`，之后每次启动都校验失败。

### 7.3 修复决策树

对每个版本，先判断**列是否存在**：

```text
列已存在 + history success=0
  -> 标记 success=1（不要重跑，否则 Duplicate column）

列不存在 + history success=0
  -> 删除失败记录，重启让 Flyway 重跑

列已存在 + history 无记录
  -> 更早版本都成功时，补写成功记录
  -> 更早版本未成功时，不要补写，交给 Flyway 顺序执行

列不存在 + history 无记录
  -> 不处理，Flyway 正常执行
```

对应 SQL 判断：

```sql
SELECT installed_rank, version, description, success
FROM flyway_schema_history
WHERE version IN ('2','3','4','5')
ORDER BY installed_rank;

SELECT COUNT(*) FROM information_schema.columns
WHERE table_schema = DATABASE()
  AND table_name = 'run'
  AND column_name = 'start_claimed_at';
```

### 7.4 批量修复脚本

仓库提供：

```text
docs/dev-ops/flyway-repair.sql
```

执行：

```bash
docker exec -i -e MYSQL_PWD='你的root密码' mysql8 \
  mysql -uroot ai_agent_platform \
  < docs/dev-ops/flyway-repair.sql
```

脚本逐版本处理，输出类似：

```text
V2: 已是成功状态，无需处理
V3: 列已存在，失败记录已标记成功
V4: 列已存在且无记录，已补写成功记录
V5: 列已存在且无记录，已补写成功记录
```

然后重启后端：

```bash
docker compose -f docker-compose-app.yml up -d --force-recreate agent-workbench-scaffold-backend
docker compose -f docker-compose-app.yml logs -f --tail=200 agent-workbench-scaffold-backend
```

### 7.5 重要约束

1. **不要修改已经执行过的迁移文件**，否则 checksum 变化会导致所有环境校验失败；
2. 修复脚本是幂等的，可以重复执行；
3. 补写 history 时 checksum 必须和仓库文件一致；
4. 修复前先备份数据库；
5. 长期方案：已有 schema 的库用 `baseline-on-migrate` + 明确 baseline 版本，而不是让 V2~V5 逐个失败。

---

## 8. 故障排查手册

> 排查顺序建议：**先看后端是否启动 -> 再看网络是否可达 -> 再看 CORS -> 最后看 Cookie / 鉴权**。

### 8.1 Flyway：`Detected failed migration to version N`

**现象**

```text
Validate failed: Migrations have failed validation
Detected failed migration to version 2 (run start claim).
```

**根因**

`flyway_schema_history` 里对应版本 `success=0`。

**处理**

按 7.3 判断列是否存在，再执行 `flyway-repair.sql`。

**不要**

- 不要直接删除失败记录后重启（列已存在会 `Duplicate column`）；
- 不要修改已执行过的迁移文件。

---

### 8.2 MySQL：`ERROR 1045 (28000): Access denied`

**现象**

```text
Access denied for user 'root'@'localhost' (using password: YES)
```

**根因**

- root 密码不对；
- root 只允许 localhost，不允许容器网段；
- 容器初始化过，`MYSQL_ROOT_PASSWORD` 和实际密码不一致。

**处理**

优先用 `.env` 里的应用账号：

```bash
docker exec -i -e MYSQL_PWD='你的DB_PASSWORD' mysql8 \
  mysql -u'你的DB_USERNAME' ai_agent_platform \
  < ./flyway-repair.sql
```

只有 root 时，从容器环境读密码：

```bash
docker inspect mysql8 \
  --format '{{range .Config.Env}}{{println .}}{{end}}' \
  | grep MYSQL_ROOT_PASSWORD
```

**避免**

- 不要把密码写在命令行 `-p密码`（会进 shell 历史）；
- 用 `MYSQL_PWD` 或 `--password-stdin`。

---

### 8.3 网络：`Unknown host mysql8`

**根因**

backend 和 mysql8 不在同一个 Docker 网络。

**诊断**

```bash
docker network inspect my-network \
  --format '{{range .Containers}}{{.Name}} {{end}}'
```

**处理**

```bash
docker network connect my-network mysql8
docker compose -f docker-compose-app.yml up -d --force-recreate agent-workbench-scaffold-backend
```

---

### 8.4 启动：占位符无法解析

**现象**

```text
Could not resolve placeholder 'DB_URL' in value "${DB_URL}"
```

**根因**

`.env` 缺变量，或 compose 没把变量传给容器。

**处理**

1. 看报错里的变量名；
2. 补 `.env`；
3. 确认 compose 的 `environment` 有对应项；
4. `docker compose config` 检查最终展开结果。

---

### 8.5 前端：`Failed to fetch`

**含义**

浏览器没有拿到后端响应，不是账号密码错误。

**按顺序排查**

| 检查 | 命令 / 方法 | 结论 |
|---|---|---|
| 后端是否启动 | `docker compose ps` | 不是 `Up` 就看日志 |
| 服务器本机是否可达 | `curl http://127.0.0.1:8091/...` | 失败看后端 |
| 外网是否可达 | 从本地 `curl http://服务器IP:8091/...` | 超时看安全组/防火墙 |
| CORS 预检 | `curl -i -X OPTIONS ...` | 缺 `Access-Control-Allow-Origin` 看 `FRONTEND_ORIGIN` |
| API 地址 | 浏览器 Network 面板 | 是否打到了 `localhost` |

---

### 8.6 CORS：预检失败 / 浏览器报跨域

**根因**

`FRONTEND_ORIGIN` 和浏览器地址不完全一致。

**要求**

- 必须带协议：`http://` / `https://`；
- 必须带端口：`:3000`；
- 不能带结尾 `/`；
- 多个 Origin 用英文逗号分隔。

**验证**

```bash
curl -i -X OPTIONS http://服务器IP:8091/api/v1/platform/login \
  -H 'Origin: http://服务器IP:3000' \
  -H 'Access-Control-Request-Method: POST' \
  -H 'Access-Control-Request-Headers: content-type'
```

正常应包含：

```text
Access-Control-Allow-Origin: http://服务器IP:3000
Access-Control-Allow-Credentials: true
```

---

### 8.7 登录成功，但点会话 / 进工作台又回登录页

**这是本次上线最关键的问题。**

**现象**

- 游客登录成功；
- 首页正常；
- 点会话或进入 DrawIO 后跳回 `/login?expired=1`。

**根因**

`ai_session` 是 `Secure` Cookie，但站点是 `http://`，浏览器丢弃了它。

链路：

```text
登录成功
  -> Set-Cookie: ai_session=...; Secure
  -> 浏览器在 HTTP 下不保存
  -> 下一个鉴权请求 401
  -> 前端 http.ts 清登录态并跳登录页
```

**诊断**

```bash
curl -s -i -X POST http://127.0.0.1:8091/api/v1/platform/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin"}' | grep -i set-cookie
```

如果输出里有 `Secure`，就是这个问题。

**处理（HTTP 临时访问）**

`.env`：

```bash
FRONTEND_ORIGIN=http://服务器IP:3000
JWT_COOKIE_SECURE=false
JWT_COOKIE_SAME_SITE=Lax
```

后端 compose 的 `environment` 确保有：

```yaml
- AI_SECURITY_JWT_COOKIE_SECURE=${JWT_COOKIE_SECURE:-true}
- AI_SECURITY_JWT_COOKIESAMESITE=${JWT_COOKIE_SAME_SITE:-Lax}
```

> 旧镜像的 `application-prod.yml` 里 `cookie-secure: true` 是硬编码的，
> 只设 `JWT_COOKIE_SECURE=false` 不会生效；必须用
> `AI_SECURITY_JWT_COOKIE_SECURE` 覆盖 Spring 的配置项。

重建：

```bash
docker compose -f docker-compose-app.yml up -d --force-recreate agent-workbench-scaffold-backend
docker compose -f docker-compose-app.yml exec agent-workbench-scaffold-backend env | grep -i JWT
```

验证 `Set-Cookie` 不再带 `Secure`，然后清浏览器旧 Cookie 重新登录。

**不同环境的处理**

| 场景 | `JWT_COOKIE_SECURE` | `SameSite` | 说明 |
|---|---|---|---|
| 本地 HTTP | `false` | `Lax` | 开发默认 |
| 线上 HTTP + IP | `false` | `Lax` | 临时方案 |
| 线上 HTTPS 同域 | `true` | `Lax` | 推荐 |
| 前后端不同主域 + HTTPS | `true` | `None` | 必须 HTTPS |
| 前后端不同主域 + HTTP | - | - | 不可行，改同域或上 HTTPS |

---

### 8.8 数据库“没有数据，好像不能用”

**先区分两件事**

| 问题 | 结论 |
|---|---|
| 游客登录 | 不依赖数据库数据，空库也能登录 |
| 正式账号 | 需要 `platform_user` 预置记录 |
| 历史会话 / 图表 | 需要 `platform_session` / `platform_asset` 数据 |
| Agent 列表 | 来自 `agent-draw-io.yml`，不依赖数据库 |

**只导结构会怎样**

- 表在，数据为空；
- 游客可以登录；
- 会话列表为空；
- 正式账号登录失败（`platform_user` 没记录）。

**补预置账号**

```bash
docker exec -i -e MYSQL_PWD='你的root密码' mysql8 \
  mysql -uroot ai_agent_platform \
  < docs/dev-ops/mysql/sql/platform.sql
```

预置账号：`user1 / 123456`（上线后建议改掉）。

**迁移历史数据**

```bash
mysqldump -h127.0.0.1 -uroot -p --no-create-info ai_agent_platform \
  platform_session platform_asset > history-data.sql
```

---

### 8.9 MySQL 8：`Public Key Retrieval is not allowed`

**根因**

MySQL 8 默认 `caching_sha2_password`，非 SSL 连接需要允许公钥检索。

**处理**

JDBC URL 加：

```text
&allowPublicKeyRetrieval=true
```

或启用 SSL。

---

### 8.10 前端请求打到 `localhost`

**根因**

- 镜像构建时把 `NEXT_PUBLIC_API_BASE_URL` 内联成了 localhost；
- 容器启动时没有注入运行时变量；
- `entrypoint.sh` 没执行或 `env-config.js` 没生成。

**诊断**

```bash
docker compose -f docker-compose-app.yml exec agent-workbench-scaffold-frontend \
  cat /app/public/env-config.js
```

**处理**

- 确认 compose 传了 `NEXT_PUBLIC_API_BASE_URL`；
- 重启前端容器；
- 浏览器强制刷新，确认加载了新的 `env-config.js`。

---

### 8.11 重启后历史图表打不开

**根因**

`data/blobs` 没挂载，容器重建后产物丢失。

**处理**

compose 里确认：

```yaml
volumes:
  - ./data/blobs:/data/ai-agent/blobs
```

并保证 `PLATFORM_BLOB_DIR=/data/ai-agent/blobs`。

---

### 8.12 端口冲突

**现象**

```text
Bind for 0.0.0.0:8091 failed: port is already allocated
```

**处理**

```bash
lsof -nP -iTCP:8091 -sTCP:LISTEN
```

改 `.env` 的 `SERVER_PORT` 或停掉占用进程。

---

### 8.13 容器反复重启

**排查顺序**

```bash
docker compose -f docker-compose-app.yml ps
docker compose -f docker-compose-app.yml logs --tail=200 agent-workbench-scaffold-backend
```

常见原因：

| 日志关键字 | 原因 |
|---|---|
| `Could not resolve placeholder` | 缺环境变量 |
| `Access denied` | 数据库账号/密码/网络 |
| `Detected failed migration` | Flyway 失败记录 |
| `Unknown host` | Docker 网络 |
| `Port already in use` | 端口冲突 |
| `JWT_SECRET` / `secret 未配置` | 密钥缺失或长度不足 |

---

### 8.14 手动微调编辑器一直空白

**现象**

点「手动微调」后 iframe 一直空白，约 10 秒提示：

```text
编辑器长时间未加载：当前网络可能无法访问 embed.diagrams.net，
可配置 NEXT_PUBLIC_DRAWIO_EMBED_URL 指向自托管的 draw.io。
```

**根因**

`embed.diagrams.net` 在国内网络经常不可达，浏览器加载不到 draw.io 的 HTML/JS。
`viewer.diagrams.net` 也可能同样不可达，表现为预览空白。

这不是前端代码问题，换网络或代理能打开，但生产不能依赖用户网络。

**处理：自托管 draw.io（独立编排）**

draw.io 是纯静态服务，几乎不随业务发版，单独放在 `docker-compose-drawio.yml`，
与应用 compose 解耦：应用升级/回滚不会重启它，它自己也很少需要动。

镜像使用团队私有仓库的固定版本（由 `docker.m.daocloud.io/jgraph/drawio`
同步而来），不依赖 Docker Hub：

```yaml
# docker-compose-drawio.yml
name: agent-workbench-drawio

services:
  drawio:
    image: ${DRAWIO_IMAGE:-crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com/shenzhien/jgraph-drawio:32.8.2}
    container_name: agent-workbench-scaffold-drawio
    restart: always
    ports:
      - "${DRAWIO_PORT:-8092}:8080"
    environment:
      - TZ=PRC
    volumes:
      # 开 gzip + 关 sendfile，首屏从 23MB 降到约 7MB，见 8.15
      - ./drawio/server.xml:/usr/local/tomcat/conf/server.xml:ro
      - ./drawio/web.xml:/usr/local/tomcat/conf/web.xml:ro
```

`.env`：

```bash
DRAWIO_IMAGE=crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com/shenzhien/jgraph-drawio:32.8.2
DRAWIO_PORT=8092
NEXT_PUBLIC_DRAWIO_EMBED_URL=http://<服务器IP>:8092
NEXT_PUBLIC_DRAWIO_VIEWER_URL=http://<服务器IP>:8092/js/viewer-static.min.js
```

> `NEXT_PUBLIC_DRAWIO_EMBED_URL` 必须是**带协议的完整地址**（`http://` 或
> `https://`），因为前端用 `new URL(baseUrl)` 拼接 `?embed=1&proto=json`。
> 只写 `1.2.3.4:8092` 会抛 `Invalid URL`，弹窗直接空白。

启动并验证：

```bash
docker compose -f docker-compose-drawio.yml pull
docker compose -f docker-compose-drawio.yml up -d
docker compose -f docker-compose-drawio.yml ps

curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8092/
# 200

curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8092/js/viewer-static.min.js
# 200
```

**为什么服务器 curl 通、浏览器还是空白**

| 原因 | 处理 |
|---|---|
| 8092 没在安全组/防火墙放行 | 放行 TCP 8092，从本地浏览器 `curl` 验证 |
| 页面 HTTPS + draw.io HTTP | 给 draw.io 配 HTTPS 子域名 |
| 浏览器缓存旧 `env-config.js` | 强制刷新或重新登录 |
| URL 带了结尾 `/` 或子路径 | 用根地址，如 `http://IP:8092` |
| 容器名/端口写错 | `docker compose ps` + `curl` 验证 |
| 容器 `Restarting` + `exec format error` | 拉到单架构镜像，确认 tag 是多架构索引（见下） |

**正式环境推荐**

```text
https://drawio.example.com  ->  127.0.0.1:8092
```

```bash
NEXT_PUBLIC_DRAWIO_EMBED_URL=https://drawio.example.com
NEXT_PUBLIC_DRAWIO_VIEWER_URL=https://drawio.example.com/js/viewer-static.min.js
```

**镜像来源与升级**

- 镜像已固定在团队阿里云私有仓库：`shenzhien/jgraph-drawio:32.8.2`；
- 该 tag 是多架构索引（`linux/amd64` + `linux/arm64`），AMD 服务器和
  Apple Silicon 都能直接拉取，不会再出现 platform mismatch；
- 服务器只需能 `docker login` 阿里云仓库，不再访问 Docker Hub；
- 升级时把新版本同步到私有仓库，改 `.env` 的 `DRAWIO_IMAGE`，再
  `docker compose -f docker-compose-drawio.yml pull && ... up -d`；
- 不要用 `latest`，否则回滚时无法确定具体版本。

检查是否为多架构：

```bash
docker buildx imagetools inspect \
  crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com/shenzhien/jgraph-drawio:32.8.2
# Manifests 里应同时有 linux/amd64 和 linux/arm64
```

若从 `docker.m.daocloud.io` 同步时只取了单架构，可重打成多架构索引：

```bash
docker buildx imagetools create \
  --tag <私有仓库>/jgraph-drawio:32.8.2 \
  docker.m.daocloud.io/jgraph/drawio@sha256:<amd64-digest> \
  docker.m.daocloud.io/jgraph/drawio@sha256:<arm64-digest>
```

> draw.io 容器本身无状态，图表 XML 仍然保存在应用的 `platform_session` /
> `platform_asset` / blob 中，不需要给 draw.io 挂数据卷。

### 8.15 draw.io 首次加载特别慢（gzip + sendfile）

**现象**

第一次打开「手动微调」（或换浏览器、清缓存后）编辑器转圈很久；
第二次明显变快。DevTools Network 里能看到 `app.min.js` 12.3MB、
`extensions.min.js` 4.8MB、`stencils.min.js` 3.9MB 等文件慢速下载。

**根因**

draw.io 镜像里的 Tomcat 有两处默认配置导致资源不压缩：

1. 8080 Connector `compression="off"`，资源原样下发（首屏约 23MB）；
2. 即使开了 gzip，`DefaultServlet` 默认 `sendfileSize=48`(KiB)：
   大于 48KB 的静态文件会走 sendfile 直接写 socket，**绕过 gzip**。
   draw.io 的核心资源全部 >48KB，所以只改 Connector 不够。

**修复**

从镜像原样复制两份配置文件后只改参数，随 compose 只读挂载：

| 文件 | 挂载点 | 改动 |
| --- | --- | --- |
| `docs/dev-ops/drawio/server.xml` | `/usr/local/tomcat/conf/server.xml` | 8080 Connector 加 `compression="on"`、`compressionMinSize="1024"`、`compressableMimeType=...` |
| `docs/dev-ops/drawio/web.xml` | `/usr/local/tomcat/conf/web.xml` | `default` servlet 加 `sendfileSize=-1` |

效果（本地实测，`--compressed`）：`app.min.js` 12.3MB → 2.88MB，
`extensions.min.js` 4.8MB → 1.24MB，`stencils.min.js` 3.9MB → 2.96MB，
`viewer-static.min.js` 9.2MB → 4.18MB，`grapheditor.css` 0.38MB → 75KB。

**验证**

```bash
curl -s -H 'Accept-Encoding: gzip' -D - -o /dev/null \
  http://127.0.0.1:8092/js/app.min.js | grep -i content-encoding
# 期望：Content-Encoding: gzip

curl -s -m 120 --compressed -o /dev/null -w '%{size_download}\n' \
  http://127.0.0.1:8092/js/app.min.js
# 期望：约 2.8MB（压缩后实际传输），不是 12268502
```

浏览器侧：DevTools → Network 看 `Content-Encoding: gzip`，
`Size`（传输）远小于 `Content-Length`（原始）即生效。

**注意**

- 镜像自带 entrypoint 在默认配置（根路径 + 不启用 SSL）下不会改写这两个文件；
- **升级 draw.io 镜像后**要重新复制新版 `conf/server.xml` / `conf/web.xml`
  再补参数，否则可能与新版 Tomcat 不兼容；
- 若前置 Nginx 已做 gzip，可只挂 `server.xml`、不挂 `web.xml`
  （但 Nginx 也要配 `gzip_types` 含 `application/javascript`、`image/svg+xml`）；
- 剩余体积主要受服务器出带宽限制，再快需要 CDN（注意 `?embed=1` 允许 iframe）。

---

## 9. 本次上线实战复盘

### 9.1 时间线

| 阶段 | 动作 | 结果 |
|---|---|---|
| 1 | 统一 `application.yml` / `dev` / `prod` | 环境切换不再依赖 `.local-config.yml` |
| 2 | 密钥迁到 `.env.local` / `.env` | 仓库不再出现明文密钥 |
| 3 | 前端接入 `window.__ENV` | 同一镜像可换域名 |
| 4 | 本地构建并推送镜像 | 服务器只 pull/up |
| 5 | 首次启动报 V2 失败 | 定位为 Flyway `success=0` |
| 6 | 修复 V2 后报 V3 失败 | 同一类问题，改为批量脚本 |
| 7 | 批量修复 V2~V5 | 后端启动成功 |
| 8 | 游客登录 `Failed to fetch` | 后端未起 / 网络 / CORS / Cookie 分步排查 |
| 9 | 登录成功但点会话回登录页 | 定位为 HTTP + Secure Cookie |
| 10 | 用 `AI_SECURITY_JWT_COOKIE_SECURE=false` 覆盖 | 游客链路跑通 |
| 11 | 手动微调弹窗一直空白 | 定位为 `embed.diagrams.net` 国内不可达 |
| 12 | 自托管 draw.io（私有仓库固定版本） | 手动微调与预览恢复 |
| 13 | 私有 tag 只同步了 arm64 | 重打成 amd64 + arm64 多架构索引 |
| 14 | draw.io 拆成独立 compose | 应用发版不再重启它 |
| 15 | 首次打开 draw.io 很慢 | 定位为 Tomcat 未压缩 + sendfile 绕过 gzip |
| 16 | 挂载 `server.xml` / `web.xml` | 首屏传输约 23MB 降到约 7MB |

### 9.2 关键教训

1. **Flyway 失败不是“删记录重启”这么简单**：MySQL DDL 自动提交，必须先判断列是否存在。
2. **旧镜像不一定认识新变量名**：新增配置项上线前，要么重建镜像，要么用 Spring 原生的 `AI_SECURITY_*` 环境变量覆盖。
3. **HTTP 下不要开 Secure Cookie**：这是“登录成功但立刻掉登录”的最常见原因。
4. **只导表结构不等于迁移完成**：预置账号、历史会话、资产都要单独处理。
5. **CORS 白名单必须精确匹配**：协议、域名、端口、结尾斜杠都算差异。
6. **密钥一旦出现在旧 compose / 日志里，就应该轮换**。
7. **不要把第三方 CDN 当成生产依赖**：`embed.diagrams.net` 在国内经常不可达，
   手动微调这类核心功能必须自托管 draw.io，并用运行时变量切换地址。
8. **“开了 gzip”不等于“大文件被压缩”**：Tomcat `sendfileSize` 会让 >48KB
   的静态文件绕过压缩；排查要看响应头和 `--compressed` 的实际传输字节，
   而不是只看文件大小。

---

## 10. 上线检查清单

### 10.1 发布前

- [ ] `mvn -q -DskipTests package` 通过
- [ ] `npx tsc --noEmit` 通过
- [ ] `npm run lint` / `npm run build` 通过
- [ ] `docker compose config` 能正常展开
- [ ] `.env` 变量齐全（对照 `env.example`）
- [ ] `JWT_SECRET` >= 32 字节
- [ ] `FRONTEND_ORIGIN` 与访问地址完全一致
- [ ] HTTP 临时访问已设 `JWT_COOKIE_SECURE=false`
- [ ] 已确认 `NEXT_PUBLIC_DRAWIO_EMBED_URL` 指向可访问的 draw.io
- [ ] 数据库已备份

### 10.2 发布后

- [ ] `docker compose -f docker-compose-app.yml ps` 全部 `Up`
- [ ] `docker compose -f docker-compose-drawio.yml ps` 为 `Up`
- [ ] 后端日志出现 `Started Application`
- [ ] Flyway `V1~V5` 全部 `success=1`
- [ ] 登录接口返回 200
- [ ] `Set-Cookie` 符合当前协议（HTTP 无 `Secure`，HTTPS 有 `Secure`）
- [ ] 游客登录 -> 点会话 -> 发消息全链路可用
- [ ] 「手动微调」弹窗能正常加载 draw.io 编辑器
- [ ] `curl -H 'Accept-Encoding: gzip'` 看 draw.io 静态资源返回 `Content-Encoding: gzip`
- [ ] 历史图表可打开
- [ ] 前端 Network 没有 401 / CORS 错误

### 10.3 安全检查

- [ ] `.env` 权限 `600`
- [ ] 仓库没有 `.env` / `.env.local` / `.local-config*`
- [ ] compose 没有明文 Key
- [ ] 旧日志 / 旧 compose 中泄露的 Key 已轮换
- [ ] MySQL 端口未对公网开放
- [ ] 正式环境使用 HTTPS

---

## 11. 附录

### 11.1 常用命令

```bash
# 查看容器
docker compose -f docker-compose-app.yml ps

# 后端日志
docker compose -f docker-compose-app.yml logs -f --tail=200 agent-workbench-scaffold-backend

# 重建单个服务
docker compose -f docker-compose-app.yml up -d --force-recreate agent-workbench-scaffold-backend

# 检查 compose 展开
docker compose -f docker-compose-app.yml config

# 检查容器环境变量
docker compose -f docker-compose-app.yml exec agent-workbench-scaffold-backend env | grep -i JWT

# 进入 MySQL
docker exec -it -e MYSQL_PWD='密码' mysql8 mysql -uai_agent ai_agent_platform

# 查看 Flyway 状态
docker exec -i -e MYSQL_PWD='密码' mysql8 mysql -uroot ai_agent_platform \
  -e "SELECT installed_rank, version, description, success FROM flyway_schema_history ORDER BY installed_rank;"
```

### 11.2 文件地图

| 路径 | 说明 |
|---|---|
| `application.yml` | 公共配置 |
| `application-dev.yml` | 本地差异 |
| `application-prod.yml` | 生产差异 |
| `agent/agent-draw-io.yml` | DrawIO 场景包 |
| `db/migration/V1~V5` | Flyway 迁移 |
| `docs/dev-ops/docker-compose-app.yml` | 生产编排（后端 + 前端） |
| `docs/dev-ops/docker-compose-drawio.yml` | 自托管 draw.io 独立编排 |
| `docs/dev-ops/drawio/server.xml` | draw.io Tomcat 配置：8080 开 gzip |
| `docs/dev-ops/drawio/web.xml` | draw.io Tomcat 配置：关闭 sendfile |
| `docs/dev-ops/env.example` | 环境变量清单 |
| `docs/dev-ops/deploy.md` | 操作版部署文档 |
| `docs/dev-ops/deployment-handbook.md` | 实战版部署手册 |
| `docs/dev-ops/nginx/drawio.conf` | 自托管 draw.io 的 HTTPS 反代示例 |
| `docs/dev-ops/flyway-repair.sql` | V2~V5 批量修复 |
| `docs/dev-ops/flyway-repair-v2.sql` | 只修 V2 |
| `docs/dev-ops/mysql/sql/platform.sql` | 平台表 + 预置账号 |
| `agent-workbench-scaffold-app/build.sh` / `push.sh` | 后端镜像 |
| `agent-workbench-scaffold-front/build.sh` / `push.sh` | 前端镜像 |
| `agent-workbench-scaffold-front/entrypoint.sh` | 运行时 env 注入 |
| `agent-workbench-scaffold-front/src/config/runtime-env.ts` | 前端运行时配置读取 |

### 11.3 术语

| 术语 | 含义 |
|---|---|
| Profile | Spring 的环境配置切换机制 |
| Flyway | 数据库版本迁移工具 |
| baseline | 已有库跳过历史迁移的基线 |
| checksum | 迁移文件内容校验值 |
| blob | 图表/PPT 等二进制或大文本产物 |
| ADK | Agent Development Kit，智能体运行时 |
| MCP | Model Context Protocol，工具接入协议 |

---

## 12. 结论

这次部署真正难的从来不是“把容器启动起来”，而是三件事：

1. **配置边界**：哪些进 YAML、哪些进环境变量、哪些必须运行时注入；
2. **数据库状态**：Flyway 历史与真实 schema 是否一致；
3. **浏览器行为**：Cookie 的 `Secure` / `SameSite` / CORS 在 HTTP 与 HTTPS 下完全不同。

把这三件事固定成流程后，后续发布就是：

```text
构建 -> 推送 -> 改 tag -> pull -> up -> 验证
```

出现问题时，按“后端是否启动 -> 网络 -> CORS -> Cookie -> 数据库”的顺序排查，基本都能在几分钟内定位。
