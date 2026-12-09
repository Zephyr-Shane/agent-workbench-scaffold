import { clearUserInfo } from '@/utils/cookie';

/**
 * 统一的 HTTP 错误。
 *
 * <p>带上 status/code，页面可以区分「登录过期」与「普通业务失败」，
 * 而不是把整段 JSON 直接展示给用户。</p>
 */
export class ApiError extends Error {
    status: number;
    code?: string;

    constructor(message: string, status: number, code?: string) {
        super(message);
        this.name = 'ApiError';
        this.status = status;
        this.code = code;
    }
}

let redirectingToLogin = false;

const expireSession = () => {
    if (typeof window === 'undefined' || redirectingToLogin) return;
    redirectingToLogin = true;
    try {
        // 客户端登录态只是展示用的缓存，服务端 HttpOnly Cookie 已失效，
        // 必须一起清掉，否则登录页看到旧 userInfo 会立刻跳回工作台。
        clearUserInfo();
    } catch {
        // ignore
    }
    if (!window.location.pathname.startsWith('/login')) {
        window.location.replace('/login?expired=1');
    }
};

/**
 * 读取错误响应并抛出 {@link ApiError}。
 *
 * <p>401 统一视为登录态过期：清本地登录缓存并重定向到登录页，
 * 避免页面在已失效的会话里继续发请求、再把原始错误渲染进对话。</p>
 */
export const throwHttpError = async (response: globalThis.Response): Promise<never> => {
    const text = await response.text();
    let code: string | undefined;
    let info: string | undefined;
    try {
        const parsed = JSON.parse(text) as { code?: unknown; info?: unknown };
        if (typeof parsed.code === 'string') code = parsed.code;
        if (typeof parsed.info === 'string') info = parsed.info;
    } catch {
        // 非 JSON 响应（网关 HTML 等）保留原文
    }

    if (response.status === 401) {
        expireSession();
    }

    const detail = info || text;
    throw new ApiError(
        detail
            ? `HTTP error! status: ${response.status}, message: ${detail}`
            : `HTTP error! status: ${response.status}`,
        response.status,
        code,
    );
};

export const isAuthError = (error: unknown): boolean => (
    error instanceof ApiError && error.status === 401
);

/** 把异常转成适合 toast 展示的一句话，避免泄露整段响应体 */
export const userFacingError = (error: unknown, fallback = '操作失败，请稍后重试'): string => {
    if (error instanceof ApiError) {
        if (error.status === 401) return '登录已过期，请重新登录';
        return error.code ? `${error.message}` : error.message;
    }
    if (error instanceof Error && error.message) return error.message;
    return fallback;
};
