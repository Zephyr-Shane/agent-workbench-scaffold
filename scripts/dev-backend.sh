#!/usr/bin/env bash
# ============================================================
# 本地启动后端（默认 dev profile）
#
# 用途：不在 IDEA 里运行时，用一条命令带上本机密钥启动。
# 密钥来源：agent-workbench-scaffold-app/.env.local（已 gitignore）
#   - 该文件只放“这台机器”的密钥，不需要随 dev/prod 切换修改
#   - 如果用 IDEA 运行，可改为在 Run Configuration -> Environment variables 中填写
#
# 用法：
#   ./scripts/dev-backend.sh
#   ./scripts/dev-backend.sh --spring-boot.run.jvmArguments="-Xmx2g"
# ============================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="$ROOT/agent-workbench-scaffold-app/.env.local"

if [ -f "$ENV_FILE" ]; then
  # set -a 让 source 进来的变量自动 export 给子进程（Spring 只读环境变量）
  set -a
  # shellcheck disable=SC1090
  . "$ENV_FILE"
  set +a
  echo "[dev] 已加载 $ENV_FILE"
else
  echo "[dev] 未找到 $ENV_FILE（可选）；将使用当前 shell / IDEA 中的环境变量"
fi

# 启动前的友好提示；缺失时直接报错，避免 Spring 抛难懂的占位符异常
: "${DB_PASSWORD:?缺少 DB_PASSWORD：请写入 app/.env.local 或 IDEA Environment variables}"
: "${DRAWIO_AI_API_KEY:?缺少 DRAWIO_AI_API_KEY：请写入 app/.env.local 或 IDEA Environment variables}"

cd "$ROOT"

# 第一次运行或改动跨模块接口后需要 install；已装过可 SKIP_INSTALL=1 跳过
if [ "${SKIP_INSTALL:-0}" != "1" ]; then
  echo "[dev] 安装模块依赖（可用 SKIP_INSTALL=1 跳过）"
  mvn -q -DskipTests -pl agent-workbench-scaffold-app -am install
fi

exec mvn -q -pl agent-workbench-scaffold-app spring-boot:run "$@"
