/**
 * 运行时环境配置。
 *
 * Next.js 会在 `npm run build` 时把 `process.env.NEXT_PUBLIC_*` 内联进 JS，
 * 构建之后只改容器环境变量不会生效。为了让「同一镜像跑 dev/prod」，
 * 生产镜像启动时由 entrypoint.sh 生成 `/env-config.js`：
 *
 *   window.__ENV = {
 *     NEXT_PUBLIC_API_BASE_URL: "...",
 *     NEXT_PUBLIC_DRAWIO_VIEWER_URL: "...",
 *     NEXT_PUBLIC_DRAWIO_EMBED_URL: "...",
 *     NEXT_PUBLIC_KERNEL_DRAWIO: "true",
 *   };
 *
 * 读取顺序：window.__ENV（运行时）-> process.env（构建期）-> 代码默认值。
 * 服务端求值时没有 window，会自动回退到构建期值/默认值。
 *
 * 变量清单见 docs/dev-ops/env.example。
 */
type RuntimeEnvKey = keyof NonNullable<Window['__ENV']>;

const readRuntimeEnv = (key: RuntimeEnvKey): string | undefined => {
  if (typeof window !== 'undefined' && window.__ENV && window.__ENV[key]) {
    return window.__ENV[key];
  }
  return undefined;
};

/**
 * 校验 draw.io 地址是否是可用的绝对 URL。
 *
 * <p>`react-drawio` 内部用 `new URL(baseUrl)` 拼接 embed 参数，
 * 传 `1.2.3.4:8088`（缺协议）会直接抛错，表现为弹窗空白且没有明显提示。
 * 这里提前拦截并退回官方默认值，同时打日志方便排查。</p>
 */
const normalizeDrawioBaseUrl = (raw: string | undefined, fallback = ''): string => {
  const value = (raw || '').trim().replace(/\/+$/, '');
  if (!value) return fallback;
  try {
    const parsed = new URL(value);
    if (parsed.protocol === 'http:' || parsed.protocol === 'https:') return value;
  } catch {
    // 落到下面的告警
  }
  console.warn(
    `[runtime-env] draw.io 地址不是合法 URL：${value}；` +
    '需要带协议，例如 http://1.2.3.4:8088。已回退到默认值。',
  );
  return fallback;
};

export const runtimeEnv = {
  /** 后端 API 基地址（浏览器直连） */
  apiBaseUrl:
    readRuntimeEnv('NEXT_PUBLIC_API_BASE_URL') ||
    process.env.NEXT_PUBLIC_API_BASE_URL ||
    'http://localhost:8091/api/v1',

  /** 只读预览：viewer-static.min.js 的地址 */
  drawioViewerUrl: normalizeDrawioBaseUrl(
    readRuntimeEnv('NEXT_PUBLIC_DRAWIO_VIEWER_URL') ||
    process.env.NEXT_PUBLIC_DRAWIO_VIEWER_URL ||
    '',
    'https://viewer.diagrams.net/js/viewer-static.min.js',
  ),

  /** 手动微调：draw.io 编辑器 iframe 地址；为空时使用 react-drawio 默认值 */
  drawioEmbedUrl: normalizeDrawioBaseUrl(
    readRuntimeEnv('NEXT_PUBLIC_DRAWIO_EMBED_URL') ||
    process.env.NEXT_PUBLIC_DRAWIO_EMBED_URL ||
    '',
  ),

  /** 灰度开关：true 时走新内核 run 事件流，否则走旧 /agent/chat_stream */
  kernelDrawioEnabled:
    (readRuntimeEnv('NEXT_PUBLIC_KERNEL_DRAWIO') ??
      process.env.NEXT_PUBLIC_KERNEL_DRAWIO ??
      '') === 'true',
};
