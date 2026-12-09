# P1 安全止血 Runbook

> 对应执行计划 `docs/architecture/execution-plan.md` 的 Phase 1。
> 目标：让项目从「不能上线」变成「有安全底座」，为后续内核改造铺路。
> **本文不包含任何真实密钥，全部脱敏。**

## 0. 实施状态（2026-12-05）

| 项 | 状态 | 说明 |
|---|---|---|
| P1-01 密钥轮换 | ⏭ 延期 | 本地测试阶段不轮换；**上线前必须执行第 2 节** |
| P1-02 清理 Git 历史 | ⏭ 改为重建仓库 | 完成 DrawIO 落地后重新 `git init`，按需配置 `.gitignore` |
| P1-03 / P1-04 配置占位符化 | ✅ | 所有 `agent-*.yml`、数据库密码改 `${ENV}`；关闭 Maven filtering |
| P1-05 / P1-06 / P1-07 鉴权与归属 | ✅ | JWT + HttpOnly Cookie；控制器统一从 token 取身份；越权返回「会话不存在」 |
| P1-08 SSRF | ✅ | 默认 https + 公网；`ai.security.custom-model.allowed-hosts` 显式放开本地自托管 |
| P1-09 XSS | ✅ | `dangerouslySetInnerHTML` 清零；CI 增加守卫 |
| P1-10 日志脱敏 | ✅ | `LogMasker` + Logback `%maskedMsg` |
| P1-11 静态 Map | ✅ | 配置写入 ADK session state |
| P1-12 CORS | ✅ | 显式 Origin 白名单 + `allowCredentials` |
| P1-13 回归用例 | ✅ | SSRF 15 + JWT 6 + 归属 5；另有 curl 实测记录 |

**当前鉴权端点**

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/v1/platform/login` | 登录成功写 `Set-Cookie: ai_session=...; HttpOnly; SameSite=Lax` |
| POST | `/api/v1/platform/logout` | 清 Cookie |
| GET | `/api/v1/platform/me` | 返回当前 token 身份 |
| 其他 | `/api/v1/**` | 必须携带有效 Cookie 或 `Authorization: Bearer`，否则 401 |

**本地自托管模型白名单**（`application-dev.yml`）：

```yaml
ai:
  security:
    custom-model:
      allow-http: true
      allowed-hosts:
        - 127.0.0.1
        - localhost
```

白名单只放行 `http`、私网与非常规端口；`userInfo`、非法路径仍然拒绝。生产环境不要开启。

---

## 1. 密钥清单（已脱敏）

### 1.1 模型 API Key

| 文件 | 行 | 字段 | 建议环境变量 |
|---|---|---|---|
| `agent/agent-draw-io.yml` | 14 | `ai.module.ai-api.api-key` | `DRAWIO_AI_API_KEY` |
| `agent/agent-ppt.yml` | 14 | 同上 | `PPT_AI_API_KEY` |
| `agent/test-agent.yml` | 14 | 同上 | `TEST_AI_API_KEY` |
| `agent/demo.yml` | 14 | 同上 | `DEMO_AI_API_KEY` |
| `agent/only-one-agent.yml` | 14 | 同上 | `ONLY_ONE_AI_API_KEY` |
| `agent/parallel_research_app.yml` | 14 | 同上 | `PARALLEL_AI_API_KEY` |

> 这些 Key 前缀均为 `sk-`，其中 `agent-draw-io.yml` 与 `agent-ppt.yml` 共用同一个 Key。

### 1.2 百度搜索 MCP Key

| 文件 | 行 | 字段 | 建议环境变量 |
|---|---|---|---|
| `agent/agent-draw-io.yml` | 23 | `sse-endpoint` 内 `api_key` | `BAIDU_MCP_API_KEY` |
| `agent/agent-ppt.yml` | 23 | 同上 | `BAIDU_MCP_API_KEY` |
| `agent/test-agent.yml` | 23, 28 | `api_key` / `ak` | `BAIDU_MCP_API_KEY` |
| `agent/demo.yml` | 24 | `api_key` | `BAIDU_MCP_API_KEY` |
| `agent/only-one-agent.yml` | 23 | `api_key` | `BAIDU_MCP_API_KEY` |
| `agent/parallel_research_app.yml` | 23 | `api_key` | `BAIDU_MCP_API_KEY` |

### 1.3 数据库密码

| 文件 | 行 | 字段 | 建议环境变量 |
|---|---|---|---|
| `application-dev.yml` | 26 | `spring.datasource.password` | `DB_PASSWORD` |
| `application-prod.yml` | 23 | 同上 | `DB_PASSWORD` |

### 1.4 Docker Compose 环境变量

`docs/dev-ops/docker-compose-app.yml` 第 20-33 行硬编码了模型 Key 和百度 Key，需改为从宿主机环境注入：

```yaml
environment:
  - AI_AGENT_CONFIG_TABLES_DRAWIOAGENT_MODULE_AI_API_API_KEY=${DRAWIO_AI_API_KEY}
  - AI_AGENT_CONFIG_TABLES_DRAWIOAGENT_MODULE_CHAT_MODEL_TOOL_MCP_LIST_0_SSE_SSE_ENDPOINT=sse?api_key=${BAIDU_MCP_API_KEY}
```

### 1.5 运行时用户 Key

`platform_model_config.api_key` 是用户在页面上填的 Key，属于运行时数据，不在本次轮换范围，但需要：

- 服务端加密存储（P1 之后的独立任务）
- 列表接口只返回 `hasApiKey`
- 日志脱敏

---

## 2. 密钥轮换（P1-01）

> **先轮换，再清历史。** 历史清理不能替代轮换，因为 Key 可能已被缓存、镜像、日志或他人 clone。

### 2.1 模型 Key

1. 登录模型网关控制台，删除/禁用旧 Key。
2. 创建新 Key，写入密码管理器。
3. 更新本地 `app/.env.local`（或 IDEA 环境变量）、CI Secret、部署环境变量。
4. **灰度期间保留旧 Key 24 小时**，确认无调用后再删除。

### 2.2 百度 MCP Key

1. 打开百度智能云 IAM → API Key 列表。
2. 禁用旧 Key，创建新 Key。
3. 更新 `BAIDU_MCP_API_KEY`。

### 2.3 数据库密码

```sql
ALTER USER 'root'@'%' IDENTIFIED BY '<新密码>';
FLUSH PRIVILEGES;
```

同步更新：

- 本地 `app/.env.local` / IDE 环境变量
- 部署机 `.env` / `docker-compose` / K8s Secret
- 备份脚本、监控脚本

### 2.4 轮换完成判定

- [ ] 旧模型 Key 调用返回 401/403
- [ ] 旧百度 Key 调用失败
- [ ] 旧数据库密码无法连接
- [ ] 新 Key 在本地、测试、生产均可用
- [ ] 所有环境变量已更新，未留下明文

---

## 3. Git 历史清理（P1-02）

> ⚠️ 会重写历史，必须提前通知所有协作者，并做好备份。

### 3.1 备份

```bash
cd /path/to/parent
git bundle create agent-workbench-scaffold-backup-$(date +%Y%m%d).bundle --all
# 或
git clone --mirror <repo> repo-backup.git
```

### 3.2 准备替换文件（不要提交）

```bash
# /tmp/replacements.txt
<旧模型 Key 1>==>***REMOVED***
<旧模型 Key 2>==>***REMOVED***
<旧百度 Key 1>==>***REMOVED***
<旧数据库密码>==>***REMOVED***
```

### 3.3 执行

```bash
brew install git-filter-repo   # 或 pip install git-filter-repo

cd agent-workbench-scaffold
git filter-repo --replace-text /tmp/replacements.txt --force

# filter-repo 默认会移除 origin，需要重新添加
git remote add origin <repo-url>
git push --force --all
git push --force --tags

rm -f /tmp/replacements.txt
```

### 3.4 清理后

- [ ] 通知所有协作者重新 clone（旧 clone 仍含历史）
- [ ] 检查 GitHub/GitLab 的 fork、PR、缓存、镜像
- [ ] 再次轮换一次 Key（历史可能已被第三方缓存）
- [ ] 启用 gitleaks pre-commit / CI

---

## 4. 配置占位符化（P1-03 / P1-04）

### 4.1 YAML 改造

```yaml
# agent/agent-draw-io.yml
ai-api:
  base-url: ${DRAWIO_AI_BASE_URL:https://apis.itedus.cn}
  api-key: ${DRAWIO_AI_API_KEY}
  completions-path: v1/chat/completions
```

```yaml
# application-dev.yml
spring:
  datasource:
    username: ${DB_USERNAME:root}
    password: ${DB_PASSWORD}
```

### 4.2 关闭 Maven 资源过滤（关键）

`agent-workbench-scaffold-app/pom.xml` 当前是：

```xml
<resource>
  <directory>src/main/resources</directory>
  <filtering>true</filtering>
  <includes>
    <include>**/**</include>
  </includes>
</resource>
```

`filtering=true` 会在**构建期**尝试替换 `${...}`，导致运行时环境变量失效。改为：

```xml
<resource>
  <directory>src/main/resources</directory>
  <filtering>false</filtering>
</resource>
```

> 如果未来确实需要构建期变量，使用 `@...@` 分隔符，并只对特定文件开启 filtering，不要全局开启。

### 4.3 本地开发

变量清单见 `docs/dev-ops/env.example`。本地二选一：

1. **IDEA**：Run Configuration → Environment variables 填入变量，不产生文件。
2. **命令行**：把变量写进 `agent-workbench-scaffold-app/.env.local`（已在 `.gitignore`），
   然后执行 `./scripts/dev-backend.sh`，脚本会 `source` 后启动 Spring Boot。

```bash
# agent-workbench-scaffold-app/.env.local
export DRAWIO_AI_API_KEY="..."
export BAIDU_MCP_API_KEY="..."
export DB_PASSWORD="..."
```

> 这些变量由 shell/IDE 注入，Spring 只读环境变量；
> 不再使用 `spring.config.import: optional:file:./.local-config.yml`。
> 生产环境通过部署机 `.env` / CI Secret / K8s Secret 注入。

### 4.4 验收

```bash
git grep -nE 'sk-[A-Za-z0-9_-]{10,}' -- . ':!*.md' || echo "no model key"
gitleaks detect --source . --no-git
```

- [ ] 仓库当前文件无明文 Key
- [ ] 关闭 filtering 后应用仍能启动
- [ ] 环境变量缺失时启动报错清晰（而不是静默用空 Key）

---

## 5. 鉴权设计（P1-05 / P1-06 / P1-07）

### 5.1 登录接口

```
POST /api/v1/auth/login
{ "username": "...", "password": "..." }

200 { "accessToken": "...", "expiresIn": 7200, "user": {...} }
401 { "code": "AUTH_FAILED", "info": "账号或密码错误" }
```

### 5.2 Token 形式

二选一，推荐 **HttpOnly Cookie**：

| 方式 | 优点 | 缺点 |
|---|---|---|
| `Authorization: Bearer` | 前端可控、易调试 | 需防 XSS 读取 |
| HttpOnly Cookie | XSS 读不到 | 需 CSRF 防护 |

推荐：

```
Set-Cookie: ai_session=<jwt>; HttpOnly; Secure; SameSite=Lax; Path=/
```

### 5.3 JWT Claims

```json
{
  "sub": "user_123",
  "ws": "ws_default",
  "role": "official",
  "iat": 1764900000,
  "exp": 1764907200,
  "jti": "uuid"
}
```

- `JWT_SECRET` 从环境变量注入，长度 ≥ 32 字节。
- 支持 `kid` 轮换；旧 token 在过期前仍可验证。
- 不要把 API Key、密码放进 JWT。

### 5.4 Spring Security 配置

```java
http
  .csrf(csrf -> csrf.disable())              // 用 SameSite + 自定义头补偿
  .cors(cors -> cors.configurationSource(corsConfigurationSource()))
  .sessionManagement(s -> s.sessionCreationPolicy(STATELESS))
  .authorizeHttpRequests(auth -> auth
      .requestMatchers("/api/v1/auth/login", "/actuator/health").permitAll()
      .anyRequest().authenticated())
  .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
```

### 5.5 身份注入

- 新增 `CurrentUser` 解析器：

```java
@GetMapping("/sessions")
public Response<List<SessionDTO>> list(@CurrentUser Actor actor) {
    return service.list(actor.workspaceId(), actor.userId());
}
```

- **删除 DTO 中的 `userId` 字段**；为兼容期可保留但忽略。
- 所有 Repository 方法显式接收 `workspaceId`。
- 越权返回 404，不泄露资源是否存在。

### 5.6 游客模式

- 游客登录签发 `role=guest` 的短期 token。
- 游客数据归 `ws_guest`，不落用户 Key。
- 游客 token 有效期短（如 24h），不支持刷新。

### 5.7 验收

- [ ] 无 token 访问业务接口 → 401
- [ ] 伪造/过期 token → 401
- [ ] 用户 A 访问用户 B 的 session/asset → 404
- [ ] 前端 Cookie 无法被 JS 读取
- [ ] CORS 只允许白名单 Origin

---

## 6. SSRF 防护（P1-08）

### 6.1 规则

1. 只允许 `https`（本地开发可放行 `http://127.0.0.1` 的显式白名单）。
2. 解析 DNS 后校验**所有** A/AAAA 记录：
   - 拒绝 `isLoopbackAddress`
   - 拒绝 `isSiteLocalAddress`（10/8、172.16/12、192.168/16）
   - 拒绝 `isLinkLocalAddress`（169.254/16、fe80::/10）
   - 拒绝 `isAnyLocalAddress`（0.0.0.0）
   - 拒绝 `100.64.0.0/10`（CGNAT）
   - 拒绝 IPv6 唯一本地地址 `fc00::/7`
3. 连接时使用已解析的 IP（pin），防 DNS rebinding。
4. 禁止跟随重定向。
5. 端口白名单：443（以及显式配置的端口）。
6. 生产环境建议统一走 egress proxy。

### 6.2 验收

- [ ] `http://127.0.0.1:8080` 被拒
- [ ] `http://10.0.0.1` 被拒
- [ ] `http://169.254.169.254` 被拒
- [ ] 解析到内网 IP 的域名被拒
- [ ] 302 到内网被拒

---

## 7. 日志脱敏（P1-10）

- 统一 `LogMasker`：对 `sk-*`、`Bearer *`、`api_key=*`、`password=*` 做替换。
- 禁止打印完整 prompt、完整 XML、完整请求体。
- 只打印 hash 或前 4 位 + 长度。
- 日志配置中关闭第三方 HTTP client 的 header debug。

验收：

```bash
grep -rE 'sk-[A-Za-z0-9]{10,}' logs/ || echo "clean"
```

---

## 8. P1 执行顺序

| 顺序 | 任务 | 是否可自动完成 | 备注 |
|---|---|---|---|
| 1 | P1-01 轮换密钥 | ❌ 需要你在控制台操作 | 先做，其他都依赖它 |
| 2 | P1-02 清 Git 历史 | ⚠️ 需确认后执行 | 会重写历史 |
| 3 | P1-03/04 占位符 + 关闭 filtering | ✅ | 改 YAML / pom |
| 4 | P1-05/06/07 鉴权与归属 | ✅ | 改动较大，需前端配合 |
| 5 | P1-08 SSRF | ✅ | 新增 SafeHttpClient |
| 6 | P1-09 XSS | ✅ 已完成 | PPT 已改纯文本渲染 |
| 7 | P1-10 日志脱敏 | ✅ | 新增 LogMasker |
| 8 | P1-11 移除静态 Map | ✅ | 需设计配置传递方式 |
| 9 | P1-12 CORS | ✅ | 与 Security 一起 |
| 10 | P1-13 安全回归用例 | ✅ | 最后补 |

---

## 9. 完成判定（Gate 1）

- [ ] 仓库当前文件 + Git 历史均无明文密钥
- [ ] 所有环境变量从 Secret 注入
- [ ] 无 token 不能访问业务接口
- [ ] 跨用户/跨 workspace 访问返回 404
- [ ] SSRF 用例全部被拒
- [ ] PPT 注入不执行脚本（已完成）
- [ ] 日志无 Key 片段
- [ ] 安全回归用例纳入 CI
