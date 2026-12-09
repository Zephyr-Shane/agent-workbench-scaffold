#!/usr/bin/env bash
# 本地 CI：与 .github/workflows/ci.yml 保持一致
# 用法：./scripts/ci-local.sh [--backend-only|--frontend-only|--quick]

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FRONT="$ROOT/agent-workbench-scaffold-front"
MODE="${1:-all}"

log() { printf '\n\033[1;34m[ci]\033[0m %s\n' "$*"; }
fail() { printf '\n\033[1;31m[ci] FAILED:\033[0m %s\n' "$*" >&2; exit 1; }

run_backend() {
  # install 一次，保证模块间新增的方法在本轮测试中可见
  log "backend: install (skip tests)"
  (cd "$ROOT" && mvn -q -DskipTests install) || fail "backend install"

  log "backend: security unit tests (domain)"
  (cd "$ROOT" && mvn -q -pl agent-workbench-scaffold-domain test) || fail "domain unit tests"

  log "backend: security unit tests (trigger)"
  (cd "$ROOT" && mvn -q -pl agent-workbench-scaffold-trigger test) || fail "trigger unit tests"

  log "backend: architecture rules"
  (cd "$ROOT" && mvn -q -pl agent-workbench-scaffold-architecture-test test) || fail "architecture rules"

  log "backend: drawio eval"
  (cd "$ROOT" && ./scripts/eval-drawio.sh) || fail "drawio eval"
}

run_frontend() {
  [ -d "$FRONT/node_modules" ] || fail "frontend deps missing, run: cd $FRONT && npm ci"

  log "frontend: typecheck"
  (cd "$FRONT" && npx tsc --noEmit) || fail "frontend typecheck"

  log "frontend: XSS guard"
  if grep -R "dangerouslySetInnerHTML" -n "$FRONT/src/app" >/dev/null 2>&1; then
    fail "dangerouslySetInnerHTML is forbidden; render text nodes instead"
  fi

  log "frontend: lint"
  (cd "$FRONT" && npm run lint) || fail "frontend lint"
}

case "$MODE" in
  --backend-only) run_backend ;;
  --frontend-only) run_frontend ;;
  --quick)
    log "quick: backend compile only"
    (cd "$ROOT" && mvn -q -DskipTests compile) || fail "backend compile"
    ;;
  all)
    run_backend
    run_frontend
    ;;
  *)
    fail "unknown option: $MODE"
    ;;
esac

log "done"
