import { runtimeEnv } from '@/config/runtime-env';

export const API_CONFIG = {
  // 优先级：window.__ENV（运行时注入）-> process.env（构建期）-> 本地默认值。
  // 这样同一个前端镜像可以在不同环境复用，换域名不需要重新 build。
  BASE_URL: runtimeEnv.apiBaseUrl,
};
