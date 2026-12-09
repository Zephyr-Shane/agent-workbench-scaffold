#!/usr/bin/env bash
# ============================================================
# 构建后端镜像
#
# 镜像名与 push.sh 保持一致，可用环境变量覆盖：
#   NAMESPACE / IMAGE_NAME / IMAGE_TAG
# ============================================================
set -euo pipefail

NAMESPACE="${NAMESPACE:-shenzhien}"
IMAGE_NAME="${IMAGE_NAME:-agent-workbench-scaffold-backend}"
IMAGE_TAG="${IMAGE_TAG:-1.0}"

LOCAL_IMAGE="${NAMESPACE}/${IMAGE_NAME}:${IMAGE_TAG}"
# 目标服务器架构；Apple Silicon 构建 linux/amd64 时使用 buildx
PLATFORMS="${PLATFORMS:-linux/amd64}"

echo "构建镜像: ${LOCAL_IMAGE}（平台: ${PLATFORMS}）"
docker buildx build --platform "${PLATFORMS}" --provenance=false --sbom=false --load -t "${LOCAL_IMAGE}" -f ./Dockerfile .

echo "构建完成。推送：IMAGE_TAG=${IMAGE_TAG} ./push.sh"
