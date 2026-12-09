#!/bin/sh
# ============================================================
# 前端运行时配置生成器
#
# Next.js 的 NEXT_PUBLIC_* 会在 build 时内联进 JS，构建后无法再改。
# 本脚本在容器启动时把容器环境变量写入 /env-config.js，
# 浏览器加载后在 window.__ENV 中读取，实现“同一镜像多环境”。
#
# 变量（未设置时使用默认值）：
#   NEXT_PUBLIC_API_BASE_URL          后端 API 基地址
#   NEXT_PUBLIC_DRAWIO_VIEWER_URL     只读预览 viewer-static.min.js 地址
#   NEXT_PUBLIC_DRAWIO_EMBED_URL      手动微调 draw.io 编辑器 iframe 地址
#   NEXT_PUBLIC_KERNEL_DRAWIO         是否启用新内核链路：true / false
# ============================================================

API_URL=${NEXT_PUBLIC_API_BASE_URL:-http://localhost:8091/api/v1}
VIEWER_URL=${NEXT_PUBLIC_DRAWIO_VIEWER_URL:-https://viewer.diagrams.net/js/viewer-static.min.js}
EMBED_URL=${NEXT_PUBLIC_DRAWIO_EMBED_URL:-https://embed.diagrams.net}
KERNEL_ENABLED=${NEXT_PUBLIC_KERNEL_DRAWIO:-false}

echo "Generating env-config.js: API=$API_URL EMBED=$EMBED_URL KERNEL=$KERNEL_ENABLED"

mkdir -p /app/public

# 注意：这些值会暴露给浏览器，只能放非敏感配置，不要写 Key / 密码。
cat <<EOF > /app/public/env-config.js
window.__ENV = {
  NEXT_PUBLIC_API_BASE_URL: "${API_URL}",
  NEXT_PUBLIC_DRAWIO_VIEWER_URL: "${VIEWER_URL}",
  NEXT_PUBLIC_DRAWIO_EMBED_URL: "${EMBED_URL}",
  NEXT_PUBLIC_KERNEL_DRAWIO: "${KERNEL_ENABLED}",
};
EOF

# standalone 模式下的静态资源目录（若存在则同步一份）
if [ -d "/app/.next/standalone/public" ]; then
  cp /app/public/env-config.js /app/.next/standalone/public/env-config.js
fi

# Execute the passed command
exec "$@"
