declare global {
  interface Window {
    /**
     * 运行时环境配置，由容器启动时生成的 /env-config.js 注入。
     * 只放前端可见的非敏感值（API 地址、draw.io 地址、灰度开关）。
     */
    __ENV?: {
      NEXT_PUBLIC_API_BASE_URL?: string;
      NEXT_PUBLIC_DRAWIO_VIEWER_URL?: string;
      NEXT_PUBLIC_DRAWIO_EMBED_URL?: string;
      NEXT_PUBLIC_KERNEL_DRAWIO?: string;
    };
  }
}

export {};
