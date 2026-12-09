#!/usr/bin/env bash
# ============================================================
# 构建并推送前端镜像到阿里云私有仓库
#
# 凭据三种方式（优先级从高到低）：
#   1) 已在本机执行过 docker login，凭据存在 Keychain / ~/.docker/config.json
#   2) 执行前 export ALIYUN_USERNAME / ALIYUN_PASSWORD
#   3) 脚本运行时交互输入（read -s，不回显、不落盘、不进 shell 历史）
#
# 用法：
#   ./push.sh
#   IMAGE_TAG=1.2.0 ./push.sh
#   BUILD_IMAGE=1 IMAGE_TAG=1.2.0 ./push.sh   # 先构建再推送
# ============================================================
set -euo pipefail

# 仓库与镜像参数；可用环境变量覆盖
ALIYUN_REGISTRY="${ALIYUN_REGISTRY:-crpi-aryws89tr60k6fmc.cn-hangzhou.personal.cr.aliyuncs.com}"
NAMESPACE="${NAMESPACE:-shenzhien}"
IMAGE_NAME="${IMAGE_NAME:-agent-workbench-scaffold-frontend}"
IMAGE_TAG="${IMAGE_TAG:-1.0}"

LOCAL_IMAGE="${NAMESPACE}/${IMAGE_NAME}:${IMAGE_TAG}"
REMOTE_IMAGE="${ALIYUN_REGISTRY}/${NAMESPACE}/${IMAGE_NAME}:${IMAGE_TAG}"

echo "本地镜像: ${LOCAL_IMAGE}"
echo "远程镜像: ${REMOTE_IMAGE}"

# 可选：先构建（默认不构建，假设已手动 build）
if [ "${BUILD_IMAGE:-0}" = "1" ]; then
  echo "构建镜像..."
  docker buildx build --platform "${PLATFORMS:-linux/amd64}" \
    --build-arg NEXT_PUBLIC_API_BASE_URL="${NEXT_PUBLIC_API_BASE_URL:-http://localhost:8091/api/v1}" \
    --load -t "${LOCAL_IMAGE}" .
fi

# 优先复用已有 docker login；否则用环境变量或交互输入
docker_config_has_registry() {
  [ -f "$HOME/.docker/config.json" ] && grep -q "${ALIYUN_REGISTRY%%/*}" "$HOME/.docker/config.json"
}

if [ -n "${ALIYUN_USERNAME:-}" ] && [ -n "${ALIYUN_PASSWORD:-}" ]; then
  echo "使用环境变量中的阿里云凭据登录..."
  printf '%s' "${ALIYUN_PASSWORD}" | docker login --username "${ALIYUN_USERNAME}" --password-stdin "${ALIYUN_REGISTRY}"
elif docker_config_has_registry; then
  echo "使用已有 docker login 凭据（跳过登录）"
else
  read -r -p "阿里云用户名: " ALIYUN_USERNAME
  read -r -s -p "阿里云密码: " ALIYUN_PASSWORD
  echo
  printf '%s' "${ALIYUN_PASSWORD}" | docker login --username "${ALIYUN_USERNAME}" --password-stdin "${ALIYUN_REGISTRY}"
fi

echo "打标签..."
docker tag "${LOCAL_IMAGE}" "${REMOTE_IMAGE}"

echo "推送..."
docker push "${REMOTE_IMAGE}"

echo "完成。检出地址：${REMOTE_IMAGE}"
