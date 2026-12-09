#!/usr/bin/env bash
# ============================================================
# 构建前端镜像
#
# 运行时配置由 entrypoint.sh 在容器启动时注入（见 push.sh 说明），
# 构建参数只作为没有运行时配置时的兜底。
#
# 镜像名与 push.sh 保持一致，可用环境变量覆盖：
#   NAMESPACE / IMAGE_NAME / IMAGE_TAG / NEXT_PUBLIC_API_BASE_URL
# ============================================================
set -euo pipefail

NAMESPACE="${NAMESPACE:-shenzhien}"
IMAGE_NAME="${IMAGE_NAME:-agent-workbench-scaffold-frontend}"
IMAGE_TAG="${IMAGE_TAG:-1.0}"
API_URL="${NEXT_PUBLIC_API_BASE_URL:-http://localhost:8091/api/v1}"

LOCAL_IMAGE="${NAMESPACE}/${IMAGE_NAME}:${IMAGE_TAG}"
# 目标服务器架构；Apple Silicon 构建 linux/amd64 时使用 buildx
PLATFORMS="${PLATFORMS:-linux/amd64}"

echo "构建镜像: ${LOCAL_IMAGE}（平台: ${PLATFORMS}，构建期 API: ${API_URL}）"
docker buildx build --platform "${PLATFORMS}" \
  --provenance=false \
  --sbom=false \
  --build-arg NEXT_PUBLIC_API_BASE_URL="$API_URL" \
  --load -t "${LOCAL_IMAGE}" .

echo "构建完成。推送：IMAGE_TAG=${IMAGE_TAG} ./push.sh"
