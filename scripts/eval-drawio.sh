#!/usr/bin/env bash
# DrawIO 评测：跑 packs/drawio/eval 下的全部用例，输出合法率 / 重叠率 / P95。
# 用法：./scripts/eval-drawio.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MODULE="$ROOT/agent-workbench-scaffold-domain"

cd "$ROOT"
mvn -q -pl agent-workbench-scaffold-domain test-compile
mvn -q -o -pl agent-workbench-scaffold-domain dependency:build-classpath \
  -Dmdep.outputFile="$MODULE/target/eval-classpath.txt"

java -cp "$MODULE/target/classes:$(cat "$MODULE/target/eval-classpath.txt")" \
  cn.szenith.ai.domain.packs.drawio.eval.EvalMain
