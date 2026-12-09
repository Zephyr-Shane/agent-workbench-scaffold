# 部署手册（本地构建镜像 + 服务器 Compose 运行）

> 目标：**同一份镜像跑所有环境**。环境差异只走 `SPRING_PROFILES_ACTIVE` 和部署机
> `.env`，仓库里没有任何需要手工来回改的文件。
>
> 完整实战版（含设计取舍、Flyway 决策树、Cookie/CORS 排查、上线复盘与检查清单）：
> [deployment-handbook.md](./deployment-handbook.md)

## 1. 部署模型

```text
开发机                                服务器
mvn package / npm build                docker compose pull
docker build                           docker compose up -d
docker push  ──── 私有镜像仓库 ────▶    只装 Docker
```

- 镜像使用**版本号 tag**（不要 `latest`），回滚只改 `IMAGE_TAG`。
- 服务器不安装 JDK / Node，也不需要源码。
- 所有密钥放在服务器 compose 同目录的 `.env`（权限 `600`），由 Compose 注入容器。

### 1.1 编排拆分

```text
docker-compose-app.yml      -> backend + frontend（常改，频繁发版）
docker-compose-drawio.yml   -> drawio（纯静态，几乎不改，独立编排）
mysql8                      -> 独立容器（已有）
```

draw.io 单独编排的理由：

- 它只提供静态编辑器/查看器脚本，不随业务发版；
- 应用 `up -d` / 回滚时不会顺带重启它；
- 出问题时排查范围更小（`docker compose -f docker-compose-drawio.yml ps`）。

## 2. 环境变量清单

完整清单与注释见 `docs/dev-ops/env.example`。按环境区分的只有这几类：

| 类别 | 变量 | 本地 dev | 线上 prod |
|---|---|---|---|
| profile | `SPRING_PROFILES_ACTIVE` | `dev`（可不设） | **`prod`（必设）** |
| 数据库 | `DB_URL` | 不需要（yml 固定 127.0.0.1） | 必填 |
| 数据库 | `DB_USERNAME` / `DB_PASSWORD` | `DB_PASSWORD` 必填 | 必填 |
| 鉴权 | `JWT_SECRET` | 可不设（dev 有本地默认值） | **必填，≥ 32 字节** |
| 鉴权 | `FRONTEND_ORIGIN` | 不需要 | **必填**，如 `https://example.com` |
| 模型 | `DRAWIO_AI_BASE_URL` / `DRAWIO_AI_API_KEY` | 必填 | 必填 |
| 模型 | `DRAWIO_AI_MODEL` | 可默认 | 可默认 |
| MCP | `BAIDU_MCP_API_KEY` | 必填 | 必填 |
| 前端 | `NEXT_PUBLIC_API_BASE_URL` | 默认 localhost | **必填，公网地址** |
| 前端 | `NEXT_PUBLIC_DRAWIO_VIEWER_URL` | 默认官方 CDN | 大陆网络建议自托管 |
| 前端 | `NEXT_PUBLIC_DRAWIO_EMBED_URL` | 默认官方 CDN | 大陆网络建议自托管 |
| draw.io | `DRAWIO_IMAGE` / `DRAWIO_PORT` | — | 私有仓库固定版本，默认 `8092` |
| 前端 | `NEXT_PUBLIC_KERNEL_DRAWIO` | `false` | 灰度时按需 `true` |
| 镜像 | `REGISTRY` / `NAMESPACE` / `IMAGE_TAG` | — | 必填 |

> 本地二选一：IDEA Run Configuration 的 Environment variables，或
> `agent-workbench-scaffold-app/.env.local` + `./scripts/dev-backend.sh`。
> 两者都不会进仓库。

## 3. 本地构建并推送

### 3.1 后端

```bash
cd agent-workbench-scaffold
mvn clean package -DskipTests

cd agent-workbench-scaffold-app
IMAGE_TAG=1.2.0 ./push.sh
# 或者一步完成构建 + 推送：
# BUILD_IMAGE=1 IMAGE_TAG=1.2.0 ./push.sh
```

默认构建 `linux/amd64`（大多数云服务器）；Apple Silicon 无需改，buildx 会自动交叉编译。
如果目标服务器是 ARM，加 `PLATFORMS=linux/arm64`。

### 3.2 前端

```bash
cd agent-workbench-scaffold/agent-workbench-scaffold-front
IMAGE_TAG=1.2.0 ./push.sh
# 先构建再推送：
# BUILD_IMAGE=1 IMAGE_TAG=1.2.0 ./push.sh
```

`push.sh` 凭据优先级：

1. 本机已 `docker login`（凭据在 Keychain / `~/.docker/config.json`）；
2. 环境变量 `ALIYUN_USERNAME` / `ALIYUN_PASSWORD`；
3. 交互输入（`read -s`，不回显、不落盘）。

## 4. 服务器首次部署

```bash
mkdir -p /opt/agent-workbench && cd /opt/agent-workbench

# 1) 取 compose 文件（可从仓库 scp 或直接 curl）
#    docs/dev-ops/docker-compose-app.yml   （后端 + 前端）
#    docs/dev-ops/docker-compose-drawio.yml（自托管 draw.io，独立编排）
#    docs/dev-ops/drawio/server.xml        （draw.io 开 gzip）
#    docs/dev-ops/drawio/web.xml           （draw.io 关 sendfile）
#
#    注意目录结构：两个 xml 必须放在 compose 文件同级的 drawio/ 下
#      /opt/agent-workbench/docker-compose-drawio.yml
#      /opt/agent-workbench/drawio/server.xml
#      /opt/agent-workbench/drawio/web.xml
#    否则 compose 会报 "no such file or directory: ./drawio/server.xml"。
#    scp 示例（在本地仓库根目录执行）：
#      rsync -av docs/dev-ops/docker-compose-drawio.yml root@<IP>:/opt/agent-workbench/
#      rsync -av docs/dev-ops/drawio/ root@<IP>:/opt/agent-workbench/drawio/

# 2) 创建 .env，参考 docs/dev-ops/env.example，至少包含：
cat > .env <<'EOF'
IMAGE_TAG=1.2.0
SPRING_PROFILES_ACTIVE=prod

DB_URL=jdbc:mysql://mysql8:3306/ai_agent_platform?useUnicode=true&characterEncoding=utf8&autoReconnect=true&zeroDateTimeBehavior=convertToNull&serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true
DB_USERNAME=ai_agent
DB_PASSWORD='********'

JWT_SECRET=********
FRONTEND_ORIGIN=https://your-domain.com

# 临时用 HTTP + IP 访问时（例如 http://121.196.234.229:3000）：
# FRONTEND_ORIGIN=http://121.196.234.229:3000
# JWT_COOKIE_SECURE=false

DRAWIO_AI_BASE_URL=https://your-model-gateway
DRAWIO_AI_API_KEY=********
DRAWIO_AI_MODEL=gpt-4.1
BAIDU_MCP_API_KEY=********

NEXT_PUBLIC_API_BASE_URL=https://your-domain.com/api/v1
# 自托管 draw.io（见 5.2）；用官方 CDN 时删掉这两行
NEXT_PUBLIC_DRAWIO_EMBED_URL=http://<服务器IP>:8092
NEXT_PUBLIC_DRAWIO_VIEWER_URL=http://<服务器IP>:8092/js/viewer-static.min.js
# draw.io 镜像固定版本（私有仓库，不依赖 Docker Hub）
DRAWIO_IMAGE=crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com/shenzhien/jgraph-drawio:32.8.2
DRAWIO_PORT=8092
EOF
chmod 600 .env

# 3) 登录镜像仓库（只需一次）
docker login crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com

# 4) 启动
#    draw.io 先起一次，之后基本不用管（纯静态服务）
docker compose -f docker-compose-drawio.yml pull
docker compose -f docker-compose-drawio.yml up -d

#    应用（后端 + 前端）
docker compose -f docker-compose-app.yml pull
docker compose -f docker-compose-app.yml up -d

# 5) 检查
docker compose -f docker-compose-app.yml ps
docker compose -f docker-compose-app.yml logs -f --tail=100
docker compose -f docker-compose-drawio.yml ps
```

首次启动前确认：

- [ ] MySQL 已创建库 `ai_agent_platform`，账号有 DDL 权限（Flyway 需要）；
- [ ] 服务器能访问镜像仓库；
- [ ] `FRONTEND_ORIGIN` 与浏览器地址完全一致（协议 + 域名 + 端口）；
- [ ] 前端 `NEXT_PUBLIC_API_BASE_URL` 是浏览器可访问的地址，不是容器内地址；
- [ ] `NEXT_PUBLIC_DRAWIO_*` 指向浏览器可访问的 draw.io（官方 CDN 或自托管）；
- [ ] `./data/blobs`、`./log` 目录可写并会持久化。

## 5. 升级与回滚

```bash
# 升级：先改 .env 里的 IMAGE_TAG，再
docker compose -f docker-compose-app.yml pull
docker compose -f docker-compose-app.yml up -d

# 回滚：把 IMAGE_TAG 改回上一个版本，重复上面两条命令
```

Flyway 迁移是向前兼容的：回滚应用版本不会自动回滚数据库，涉及破坏性变更时要单独写
down migration 或备份恢复。

### 5.1 Flyway 失败迁移修复（V2 ~ V5）

如果后端启动报：

```text
Validate failed: Migrations have failed validation
Detected failed migration to version 2 (run start claim).
```

或版本 3/4/5，说明数据库 `flyway_schema_history` 里对应版本留下了 `success=0`。

常见原因：

- MySQL 的 DDL 会自动提交，执行中断时列可能已经加上，但 history 记录为失败；
- 数据库从已有 schema / dump 初始化，V2~V5 的列已经存在，普通 `ALTER TABLE`
  会报 `Duplicate column name`，随后被 Flyway 记为失败。

所以必须**先判断列是否已经存在**，不能直接删记录。

各版本对应的列：

| 版本 | 表 | 列 |
|---|---|---|
| V2 | `run` | `start_claimed_at` |
| V3 | `conversation` | `state_json` |
| V4 | `artifact` | `title` |
| V5 | `platform_session` | `manual_edited_at` |

仓库提供批量修复脚本，会逐版本判断并处理：

```bash
# 在部署机执行；先备份数据库
# 推荐用 .env 里的应用账号（对 ai_agent_platform.* 有全部权限）
docker exec -i -e MYSQL_PWD='你的DB_PASSWORD' mysql8 \
  mysql -u'你的DB_USERNAME' ai_agent_platform \
  < docs/dev-ops/flyway-repair.sql

# 如果只有 root：密码从 mysql8 容器环境读取
# docker inspect mysql8 --format '{{range .Config.Env}}{{println .}}{{end}}' | grep MYSQL_ROOT_PASSWORD
docker exec -i -e MYSQL_PWD='root密码' mysql8 \
  mysql -uroot ai_agent_platform \
  < docs/dev-ops/flyway-repair.sql

# 重启后端
docker compose -f docker-compose-app.yml up -d --force-recreate agent-workbench-scaffold-backend
```

脚本行为：

| 实际情况 | 脚本动作 |
|---|---|
| 列已存在 + 失败记录 | 标记 `success=1` |
| 列不存在 + 失败记录 | 删除失败记录，交给 Flyway 重跑 |
| 列已存在 + 无记录 | 补写成功记录（checksum 与仓库文件一致） |
| 列不存在 + 无记录 | 不处理，交给 Flyway 正常执行 |

只修复 V2 的话，也可以单独使用 `docs/dev-ops/flyway-repair-v2.sql`。

> 如果数据库是从已有 schema 初始化的，长期更推荐直接用 Flyway baseline
> 到一个明确版本，而不是让 V2~V5 逐个失败再修。当前脚本已能自动补齐记录。

脚本是幂等的，可以重复执行；修复后 `flyway_schema_history` 里 V2~V5 都应为
`success=1`。

### 5.2 自托管 draw.io（手动微调打不开）

现象：点「手动微调」后弹窗一直空白，约 10 秒提示：

```text
编辑器长时间未加载：当前网络可能无法访问 embed.diagrams.net，
可配置 NEXT_PUBLIC_DRAWIO_EMBED_URL 指向自托管的 draw.io。
```

根因：`embed.diagrams.net` / `viewer.diagrams.net` 在国内网络经常不可达。
浏览器拿不到 draw.io 的 HTML/JS，不是应用代码问题。

解决：使用自托管 draw.io。它是纯静态服务，单独编排在
`docker-compose-drawio.yml`，与前后端解耦，应用升级/回滚不会重启它。

镜像使用团队私有仓库的固定版本（由 `docker.m.daocloud.io/jgraph/drawio`
同步而来，已重打为 amd64 + arm64 多架构），服务器只需能访问阿里云镜像仓库：

```text
crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com/shenzhien/jgraph-drawio:32.8.2
```

1. `.env` 增加：

```bash
DRAWIO_IMAGE=crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com/shenzhien/jgraph-drawio:32.8.2
DRAWIO_PORT=8092
NEXT_PUBLIC_DRAWIO_EMBED_URL=http://<服务器IP>:8092
NEXT_PUBLIC_DRAWIO_VIEWER_URL=http://<服务器IP>:8092/js/viewer-static.min.js
```

2. 服务器安全组 / 防火墙放行 `8092`。
3. 启动 draw.io（独立编排）：

```bash
docker compose -f docker-compose-drawio.yml pull
docker compose -f docker-compose-drawio.yml up -d
docker compose -f docker-compose-drawio.yml ps
docker compose -f docker-compose-drawio.yml logs -f --tail=100
```

> 从旧版（drawio 写在 `docker-compose-app.yml` 里）迁移过来时，
> 旧容器名相同会冲突，先删掉旧容器再起新的：
>
> ```bash
> docker rm -f agent-workbench-scaffold-drawio
> docker compose -f docker-compose-drawio.yml up -d
> ```
>
> 旧项目里的孤立容器也可以用 `docker compose -f docker-compose-app.yml up -d --remove-orphans` 清理。

4. 再启动应用（draw.io 首次启动后基本不用管）：

```bash
docker compose -f docker-compose-app.yml up -d
```

5. 验证：

```bash
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8092/
# 期望 200

curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8092/js/viewer-static.min.js
# 期望 200
```

6. 浏览器强制刷新或重新登录，再打开「手动微调」。DevTools Network 里 iframe
   应该请求 `http://<服务器IP>:8092/?embed=1&proto=json...`。

> 容器状态若是 `Restarting` 且日志报 `exec format error` / platform mismatch，
> 说明拉到的是单架构旧镜像。确认私有仓库 tag 已是多架构索引：
> `docker buildx imagetools inspect <image>:32.8.2` 应同时列出 `linux/amd64`
> 和 `linux/arm64`。

注意事项：

- 必须是**浏览器**能访问 `8092`，只在服务器上 `curl` 通不够；
- 页面是 HTTPS 时，draw.io 也必须是 HTTPS，否则会被 mixed content 拦截；
- 正式环境推荐给 draw.io 配独立子域名 + 证书：

  ```text
  https://drawio.example.com  ->  127.0.0.1:8092
  ```

  ```bash
  NEXT_PUBLIC_DRAWIO_EMBED_URL=https://drawio.example.com
  NEXT_PUBLIC_DRAWIO_VIEWER_URL=https://drawio.example.com/js/viewer-static.min.js
  ```

  Nginx 反代示例见 `docs/dev-ops/nginx/drawio.conf`。

- 服务器需要能 `docker login` 阿里云私有仓库（拉取镜像的前提）；
- 升级 draw.io：把新版本同步到私有仓库，改 `.env` 的 `DRAWIO_IMAGE` 后
  `pull` + `up -d`。不要用 `latest`。
- 升级镜像后如果首次加载又变慢，见 5.3：需要重新同步本地的
  `drawio/server.xml` 和 `drawio/web.xml`。

### 5.3 draw.io 首次加载特别慢（gzip / sendfile）

现象：第一次打开「手动微调」（或换了浏览器、清了缓存）时，编辑器转圈很久，
Network 面板能看到 `app.min.js`、`extensions.min.js`、`stencils.min.js`
等文件几十秒才下完。第二次打开明显变快。

根因有两个，都在 draw.io 容器自带的 Tomcat 上：

1. 8080 的 Connector 默认 `compression="off"`，资源原样下发。
   首屏要传约 23MB：`app.min.js` 12.3MB、`extensions.min.js` 4.8MB、
   `stencils.min.js` 3.9MB、`shapes-*.min.js` 1.5MB、`grapheditor.css` 0.4MB。
2. 即使开了 gzip，Tomcat `DefaultServlet` 默认 `sendfileSize=48`(KiB)，
   大于 48KB 的静态文件走 sendfile 直接写 socket，**绕过 gzip**。
   draw.io 的核心资源全部超过 48KB，所以只开 compression 不够。

本仓库通过挂载两个文件修复（已写入 `docker-compose-drawio.yml`）：

| 文件 | 挂载到 | 改动 |
| --- | --- | --- |
| `drawio/server.xml` | `/usr/local/tomcat/conf/server.xml` | 8080 Connector 开 gzip |
| `drawio/web.xml` | `/usr/local/tomcat/conf/web.xml` | default servlet `sendfileSize=-1` |

效果（本地实测）：`app.min.js` 12.3MB → 2.9MB，`extensions.min.js`
4.8MB → 1.2MB，`stencils.min.js` 3.9MB → 3.0MB，首屏总量约 23MB → 约 7MB。
CSS/JS 剩下的部分主要受服务器出带宽限制，再快就得配 CDN 或前置 Nginx。

验证（在服务器上）：

```bash
# 1) 响应头应出现 Content-Encoding: gzip
curl -s -H 'Accept-Encoding: gzip' -D - -o /dev/null \
  http://127.0.0.1:8092/js/app.min.js | grep -iE 'content-encoding|content-length'
# 期望：Content-Encoding: gzip

# 2) 实际传输大小（--compressed 让 curl 解压，size_download 是压缩后的字节）
curl -s -m 120 --compressed -o /dev/null -w '%{size_download} 字节\n' \
  http://127.0.0.1:8092/js/app.min.js
# 期望：约 2.8MB，而不是 12MB

# 3) embed 页面仍然正常
curl -s -o /dev/null -w '%{http_code}\n' 'http://127.0.0.1:8092/?embed=1&proto=json'
# 期望 200
```

浏览器侧看 Chrome DevTools → Network，勾选 Response Headers：

- `Content-Encoding: gzip` 表示压缩生效；
- `Size` 列（压缩后传输）与 `Content-Length`（原始大小）差异明显即正常；
- 如果仍是原样大文件，先确认 compose 里两个 volumes 都在，再
  `docker compose -f docker-compose-drawio.yml up -d --force-recreate`。

补充说明：

- 这两个文件是从 `32.8.2` 镜像里原样复制后只改上述参数，镜像自带的
  entrypoint 在默认配置（根路径 + 不启用 SSL）下不会改写它们；
- **升级 draw.io 镜像后**要重新从新镜像复制 `conf/server.xml`、`conf/web.xml`
  并补上 `compression` / `sendfileSize`，否则新版 Tomcat 可能有差异；
- 如果前面已有 Nginx，可以在 Nginx 层做 gzip（`gzip_types` 记得包含
  `application/javascript`、`image/svg+xml`），此时可只保留 `server.xml`，
  避免重复压缩；
- 加 CDN 时注意 `?embed=1` 页面要允许 iframe，且不要缓存 HTML。

## 6. 环境切换原理（排查用）

```text
SPRING_PROFILES_ACTIVE=dev   -> application.yml + application-dev.yml
SPRING_PROFILES_ACTIVE=prod  -> application.yml + application-prod.yml
```

- `application.yml`：公共配置 + 默认 profile + 所有 `${ENV:default}` 占位；
- `application-dev.yml`：本地数据库地址、allow-http、非 Secure Cookie、localhost CORS；
- `application-prod.yml`：`${DB_URL}`、强制 `JWT_SECRET`、Secure Cookie、`${FRONTEND_ORIGIN}`、
  `/data/ai-agent/blobs`；
- 密钥永远只来自环境变量 / Secret，不来自仓库文件。

前端 `NEXT_PUBLIC_*` 由容器启动时 `entrypoint.sh` 写入 `/env-config.js`，
所以**换域名不需要重新构建前端镜像**，只需改 `.env` 后 `up -d`。

## 7. 常见问题

| 现象 | 原因 | 处理 |
|---|---|---|
| 后端启动报占位符无法解析 | 缺少必填环境变量 | 看报错里的变量名，补 `.env` |
| 浏览器请求打到 localhost | 前端未注入 `NEXT_PUBLIC_API_BASE_URL` | 检查前端容器环境变量，重启容器 |
| 登录后 Cookie 不生效 | `FRONTEND_ORIGIN` 不匹配或非 HTTPS | 校正域名；HTTP 临时访问设 `JWT_COOKIE_SECURE=false` |
| 登录成功，点会话又回登录页 | `ai_session` 是 Secure Cookie，HTTP 下浏览器不保存 | 按 7.1 设 `JWT_COOKIE_SECURE=false`；正式环境改用 HTTPS |
| 预览/编辑器空白 | 访问不了 `diagrams.net` | 按 5.2 启动自托管 draw.io，改 `NEXT_PUBLIC_DRAWIO_*` |
| 重启后历史图表打不开 | `data/blobs` 未挂载 | 检查 compose volume |
| Flyway 报 V2 `failed migration` | DDL 执行中断，history 留下 `success=0` | 按 5.1 用 `flyway-repair-v2.sql` 修复 |
| `Public Key Retrieval is not allowed` | MySQL 8 的 `caching_sha2_password` + 非 SSL 连接 | JDBC URL 加 `allowPublicKeyRetrieval=true`，或启用 SSL |

### 7.1 登录成功，但点会话 / 进工作台又回到登录页

现象：游客登录成功，首页正常；点一个会话或进入 DrawIO 后立刻跳回
`/login?expired=1`。

原因通常不是数据库，而是 `ai_session` Cookie 没被浏览器保存：

- 生产配置默认 `cookie-secure: true`；
- 用 `http://IP:3000` 访问时，浏览器会丢弃 `Secure` Cookie；
- 下一次请求 `query_ai_agent_config_list` / `platform/session/list` 返回 401，
  前端 `src/api/http.ts` 统一清登录态并跳登录页。

先在服务器确认：

```bash
curl -s -i -X POST http://127.0.0.1:8091/api/v1/platform/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin"}' | grep -i set-cookie
```

如果 `Set-Cookie` 里带 `Secure`，就是这个问题。

修复（HTTP 临时访问，不用重新构建镜像）：

1. `.env` 增加：

```bash
FRONTEND_ORIGIN=http://121.196.234.229:3000
JWT_COOKIE_SECURE=false
JWT_COOKIE_SAME_SITE=Lax
```

2. 后端 compose 的 `environment` 里确保有（旧镜像靠这行覆盖 YAML 里硬编码的
   `cookie-secure: true`）：

```yaml
- AI_SECURITY_JWT_COOKIE_SECURE=${JWT_COOKIE_SECURE:-true}
- AI_SECURITY_JWT_COOKIESAMESITE=${JWT_COOKIE_SAME_SITE:-Lax}
```

3. 重建后端并确认环境变量：

```bash
docker compose -f docker-compose-app.yml up -d --force-recreate agent-workbench-scaffold-backend
docker compose -f docker-compose-app.yml exec agent-workbench-scaffold-backend env | grep -i JWT
```

4. 再执行一次上面的 `curl`，`Set-Cookie` 里应该没有 `Secure`。
5. 浏览器 DevTools -> Application -> Cookies 清掉旧 `ai_session`，重新游客登录。

> 正式环境上 HTTPS 后，把 `JWT_COOKIE_SECURE` 改回 `true`。
> 前端与后端不同主域时，`SameSite=None` 必须配合 HTTPS。
>
> 如果前端用域名访问、后端却用 IP，Cookie 属于跨站，`Lax` 不会随 fetch 发送；
> 这种情况要么前后端同域（推荐 Nginx 反代），要么 HTTPS + `SameSite=None`。

## 8. 附：MySQL 是独立容器（mysql8 + my-network）

如果 MySQL 不是本 compose 里的服务，而是单独启动的容器（例如 `mysql8`），
需要保证 **后端容器和 MySQL 在同一个 Docker 网络**，并用容器名做主机名。

### 8.1 确认网络

```bash
docker network ls
docker inspect mysql8 --format '{{range $k,$v := .NetworkSettings.Networks}}{{$k}}{{"\n"}}{{end}}'
```

确认 `mysql8` 在 `my-network` 中。`docker-compose-app.yml` 已声明：

```yaml
networks:
  my-network:
    external: true
```

> 如果 `docker network ls` 里实际名字是 `dev-ops_my-network` 之类，
> 改成 `external: true` + `name: 实际网络名`。

### 8.2 `.env` 使用容器名

```bash
DB_URL=jdbc:mysql://mysql8:3306/ai_agent_platform?useUnicode=true&characterEncoding=utf8&autoReconnect=true&zeroDateTimeBehavior=convertToNull&serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true
DB_USERNAME=ai_agent
DB_PASSWORD='你的密码'
```

不要写 `127.0.0.1`，在容器里它指向后端自己。

### 8.3 在 MySQL 里创建可远程登录的账号

```bash
docker exec -it mysql8 mysql -uroot -p
```

```sql
CREATE DATABASE IF NOT EXISTS ai_agent_platform
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

CREATE USER IF NOT EXISTS 'ai_agent'@'%' IDENTIFIED BY '你的密码';
ALTER USER 'ai_agent'@'%' IDENTIFIED BY '你的密码';
GRANT ALL PRIVILEGES ON ai_agent_platform.* TO 'ai_agent'@'%';
FLUSH PRIVILEGES;
```

> 如果坚持用 `root` 连接，也必须让 root 允许从容器网段登录，
> 否则会一直报 `Access denied for user 'root'@'172.x.x.x'`：
>
> ```sql
> CREATE USER IF NOT EXISTS 'root'@'%' IDENTIFIED BY '当前root密码';
> ALTER USER 'root'@'%' IDENTIFIED BY '当前root密码';
> GRANT ALL PRIVILEGES ON *.* TO 'root'@'%' WITH GRANT OPTION;
> FLUSH PRIVILEGES;
> ```
>
> 同时 `.env` 里的 `DB_USERNAME` / `DB_PASSWORD` 必须和这个账号一致。
> 生产环境仍建议使用 `ai_agent` 专用账号。

### 8.4 验证并重启后端

```bash
# 从 my-network 里测试 DNS + 认证
docker run --rm --network my-network mysql:8.0.32 \
  mysql -hmysql8 -P3306 -uai_agent -p -e "SELECT 1;"

# 重建后端
docker compose -f docker-compose-app.yml up -d --force-recreate agent-workbench-scaffold-backend
docker compose -f docker-compose-app.yml logs -f --tail=100 agent-workbench-scaffold-backend
```

如果报 `Unknown host mysql8`，说明两个容器不在同一个网络；
如果报 `Access denied`，说明账号没建对或密码不一致。

## 9. 数据库初始化：表结构 vs 数据

Flyway 只负责 `V1~V5` 的内核表（`conversation` / `run` / `artifact` 等）。
旧平台表和预置账号在 `docs/dev-ops/mysql/sql/platform.sql`：

- `platform_user`：正式账号（预置 `user1 / 123456`）；
- `platform_session`：会话记录；
- `platform_asset`：图表/PPT 历史快照；
- `platform_model_config`：正式账号的自定义模型；
- `adk_sessions` / `adk_events`：ADK 会话与事件持久化。

### 9.1 游客登录不需要数据

`admin / admin` 走的是内存里的游客身份，不查 `platform_user`。
所以库是空的也能登录；会话列表为空是正常的，不是故障。

### 9.2 正式账号需要预置数据

只复制表结构不会带来账号。正式账号必须存在于 `platform_user`，
否则只能用游客登录。可重复执行：

```bash
docker exec -i -e MYSQL_PWD='你的root密码' mysql8 \
  mysql -uroot ai_agent_platform \
  < docs/dev-ops/mysql/sql/platform.sql
```

脚本使用 `CREATE TABLE IF NOT EXISTS` + `INSERT IGNORE`，不会覆盖已有数据。

### 9.3 只导结构会丢历史会话

会话和图表分别存在 `platform_session` / `platform_asset`（以及内核的
`artifact` 表）。如果要把本地历史带到线上，需要连数据一起导：

```bash
mysqldump -h127.0.0.1 -uroot -p --no-create-info ai_agent_platform \
  platform_session platform_asset > history-data.sql
```

> MySQL 容器只有在**首次初始化空数据目录**时才会执行
> `/docker-entrypoint-initdb.d` 下的脚本。已经有数据卷时不会重跑，
> 需要像上面一样手动执行 `platform.sql`。
