import { API_CONFIG } from '@/config/api-config';
import { Response } from '@/types/api';
import { throwHttpError } from '@/api/http';

// ===== 会话持久化 DTO =====

export interface PlatformSessionDTO {
    sessionKey: string;          // 前端会话 id
    userId: string;              // guest_<deviceId> 或正式账号 username
    userType: 'guest' | 'official';
    agentType: 'drawio' | 'ppt';
    agentId?: string;
    backendSessionId?: string;
    title?: string;
    messagesJson?: string;       // 聊天记录 JSON
    drawioXml?: string;          // Draw.io 图表 XML
    manualEditedAt?: number;     // 画布手动微调时间戳(毫秒)
    pptJson?: string;            // PPT 数据 JSON
    lastModified?: number;
    /** 关联的内核 conversation id：删除会话时用于级联清理内核数据 */
    kernelConversationId?: string;
}

export interface PlatformModelConfigDTO {
    userId?: string;
    configKey: string;
    name: string;
    baseUrl?: string;
    apiKey?: string;
    completionsPath?: string;
    model?: string;
    enabled?: boolean;
    selected?: boolean;
}

export interface LoginResult {
    user: string;
    userType: 'guest' | 'official';
    displayName?: string;
}

/** 会话资产快照（每轮生成结果的历史版本） */
export interface PlatformAssetDTO {
    id: number | string;
    agentType: string;
    assetType: string;
    summary?: string;
    /** 可读标题（内核产物优先使用模型生成的图表名） */
    title?: string;
    content: string;
    createdAt: number;
    /** 数据来源：旧 platform_asset 或 P3 内核 artifact */
    source?: 'platform' | 'kernel';
    /** 内核产物版本（同一会话内递增） */
    version?: number;
    /** 内核产物所属 turn，用于关联成本/延迟指标 */
    turnId?: string;
}

const handleResponse = async <T>(response: globalThis.Response): Promise<Response<T>> => {
    if (!response.ok) {
        return throwHttpError(response);
    }
    const data = await response.json();
    if (data.code !== "0000") {
        throw new Error(data.info || 'Unknown API error');
    }
    return data;
};

/**
 * 平台基础能力 API：登录 / 会话持久化 / 模型配置持久化
 */
export const platformApi = {
    /**
     * 登录：admin/admin -> 游客身份；其他 -> 正式账号（数据库校验）
     */
    login: async (username: string, password: string, deviceId?: string): Promise<LoginResult> => {
        const response = await fetch(`${API_CONFIG.BASE_URL}/platform/login`, {
            method: 'POST',
            credentials: 'include',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ username, password, deviceId }),
        });
        const res = await handleResponse<LoginResult>(response);
        return res.data;
    },

    /**
     * 退出登录：清空服务端 HttpOnly 会话 Cookie
     */
    logout: async (): Promise<void> => {
        try {
            await fetch(`${API_CONFIG.BASE_URL}/platform/logout`, {
                method: 'POST',
                credentials: 'include',
            });
        } catch {
            // 服务端不可用时也要允许本地退出
        }
    },

    /**
     * 拉取当前用户的会话列表（失败/为空由调用方降级为浏览器本地缓存）
     */
    sessionList: async (userId: string, agentType: 'drawio' | 'ppt'): Promise<PlatformSessionDTO[]> => {
        const response = await fetch(
            `${API_CONFIG.BASE_URL}/platform/session/list?userId=${encodeURIComponent(userId)}&agentType=${agentType}`,
            { method: 'GET', credentials: 'include' }
        );
        const res = await handleResponse<PlatformSessionDTO[]>(response);
        return res.data || [];
    },

    /**
     * 保存（upsert）单条会话
     */
    sessionSave: async (session: PlatformSessionDTO): Promise<boolean> => {
        const response = await fetch(`${API_CONFIG.BASE_URL}/platform/session/save`, {
            method: 'POST',
            credentials: 'include',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(session),
        });
        await handleResponse<boolean>(response);
        return true;
    },

    /**
     * 删除会话
     */
    sessionDelete: async (sessionKey: string, userId: string, kernelConversationId?: string): Promise<boolean> => {
        const response = await fetch(`${API_CONFIG.BASE_URL}/platform/session/delete`, {
            method: 'POST',
            credentials: 'include',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ sessionKey, userId, kernelConversationId }),
        });
        await handleResponse<boolean>(response);
        return true;
    },

    /**
     * 保存会话资产快照（agent 每次生成图表/PPT 后调用）
     * 返回快照 id，前端消息只保存这个引用；失败返回 null，不影响主流程
     */
    assetSave: async (asset: {
        sessionKey: string;
        userId: string;
        agentType: 'drawio' | 'ppt';
        assetType?: string;
        summary?: string;
        content: string;
        createdAt?: number;
    }): Promise<number | null> => {
        try {
            const response = await fetch(`${API_CONFIG.BASE_URL}/platform/asset/save`, {
                method: 'POST',
                credentials: 'include',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(asset),
            });
            const res = await handleResponse<number>(response);
            return typeof res.data === 'number' ? res.data : null;
        } catch {
            return null; // 资产快照失败不影响主流程
        }
    },

    /**
     * 查询某会话的资产快照列表（时间倒序；失败返回空）
     */
    assetList: async (userId: string, sessionKey: string): Promise<PlatformAssetDTO[]> => {
        try {
            const response = await fetch(
                `${API_CONFIG.BASE_URL}/platform/asset/list?userId=${encodeURIComponent(userId)}&sessionKey=${encodeURIComponent(sessionKey)}`,
                { method: 'GET', credentials: 'include' }
            );
            const res = await handleResponse<PlatformAssetDTO[]>(response);
            return res.data || [];
        } catch {
            return [];
        }
    },

    /**
     * 拉取正式账号的自定义模型配置（游客不调用）
     */
    modelConfigList: async (userId: string): Promise<PlatformModelConfigDTO[]> => {
        const response = await fetch(
            `${API_CONFIG.BASE_URL}/platform/model-config/list?userId=${encodeURIComponent(userId)}`,
            { method: 'GET', credentials: 'include' }
        );
        const res = await handleResponse<PlatformModelConfigDTO[]>(response);
        return res.data || [];
    },

    /**
     * 保存正式账号的自定义模型配置（全量 upsert）
     */
    modelConfigSave: async (userId: string, configs: PlatformModelConfigDTO[]): Promise<boolean> => {
        const response = await fetch(`${API_CONFIG.BASE_URL}/platform/model-config/save`, {
            method: 'POST',
            credentials: 'include',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ userId, configs }),
        });
        await handleResponse<boolean>(response);
        return true;
    },

    /**
     * 删除正式账号的单个自定义模型配置
     */
    modelConfigDelete: async (userId: string, configKey: string): Promise<boolean> => {
        const response = await fetch(`${API_CONFIG.BASE_URL}/platform/model-config/delete`, {
            method: 'POST',
            credentials: 'include',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ userId, configKey }),
        });
        await handleResponse<boolean>(response);
        return true;
    },
};
