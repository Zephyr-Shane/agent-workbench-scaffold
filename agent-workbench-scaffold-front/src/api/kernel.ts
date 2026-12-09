import { API_CONFIG } from '@/config/api-config';
import { runtimeEnv } from '@/config/runtime-env';
import { Response } from '@/types/api';
import { throwHttpError } from '@/api/http';
import { readOwnerScopedItem, removeOwnerScopedItem, writeOwnerScopedItem } from '@/utils/storage';
import type { StreamEvent } from './agent';

/**
 * 平台内核 API（/api/v1/kernel）。
 *
 * <p>P3 起 DrawIO 走「会话 → 轮次 → 运行 → 事件流 → 产物」，
 * 前端不再解析模型逐行 XML。旧 /agent/** 接口在灰度期继续可用。</p>
 */

export interface KernelConversation {
    id: string;
    workspaceId: string;
    agentId: string;
    title: string;
    status: string;
    lastTurnAt: number;
    createdAt: number;
}

export interface KernelTurn {
    id: string;
    conversationId: string;
    workspaceId: string;
    seq: number;
    userInput: string;
    status: string;
    startedAt: number;
    endedAt: number;
}

export interface KernelRun {
    id: string;
    turnId: string;
    workspaceId: string;
    runtime: string;
    status: 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
    errorCode?: string;
    lastSeq: number;
    startedAt: number;
    endedAt: number;
}

export interface KernelTurnCreated {
    turn: KernelTurn;
    run: KernelRun;
}

/** 单 run 成本 / 延迟指标（服务端从事件日志投影） */
export interface KernelRunMetrics {
    runId?: string;
    turnId?: string;
    status?: string;
    /** 整轮所有模型调用的 prompt 之和（账单口径） */
    promptTokens: number;
    /** 单次调用里最大的 prompt tokens = 本轮上下文窗口真实占用 */
    contextTokens?: number;
    candidatesTokens: number;
    totalTokens: number;
    durationMs: number;
    eventCount: number;
    toolCalls: number;
    artifactCount: number;
}

export interface KernelArtifact {
    id: string;
    conversationId: string;
    turnId: string;
    workspaceId: string;
    type: string;
    summary?: string;
    /** 模型生成的图表标题 */
    title?: string;
    contentHash: string;
    size: number;
    version: number;
    parentArtifactId?: string | null;
    createdAt: number;
}

export interface KernelEvent {
    seq: number;
    runId: string;
    type: string;
    payloadJson: string;
}

export interface KernelChatRequest {
    agentId: string;
    /** 前端会话 key：用于把平台会话与内核 conversation 关联起来 */
    sessionKey: string;
    message: string;
    /** 多模态附件（图片等），随本轮 turn 一起发送 */
    attachments?: KernelAttachment[];
    customBaseUrl?: string;
    customApiKey?: string;
    customCompletionsPath?: string;
    customModel?: string;
}

/** 内核附件：dataBase64 不含 data: 前缀 */
export interface KernelAttachment {
    name: string;
    mimeType: string;
    dataBase64: string;
}

const KERNEL_BASE = `${API_CONFIG.BASE_URL}/kernel`;

const handleResponse = async <T>(response: globalThis.Response): Promise<T> => {
    if (!response.ok) {
        return throwHttpError(response);
    }
    const data = (await response.json()) as Response<T>;
    if (data.code !== '0000') {
        throw new Error(data.info || 'Kernel API error');
    }
    return data.data;
};

const conversationKey = (sessionKey: string) => `aw.kernel.conv.${sessionKey || 'anonymous'}`;

const readStoredConversation = (sessionKey: string): string | null => {
    if (typeof window === 'undefined' || !sessionKey) return null;
    // 按登录归属隔离：游客与正式账号在同一浏览器里不能复用对方的 conversationId
    return readOwnerScopedItem(conversationKey(sessionKey));
};

const storeConversation = (sessionKey: string, conversationId: string) => {
    if (typeof window === 'undefined' || !sessionKey) return;
    writeOwnerScopedItem(conversationKey(sessionKey), conversationId);
};

const forgetConversation = (sessionKey: string) => {
    if (typeof window === 'undefined' || !sessionKey) return;
    removeOwnerScopedItem(conversationKey(sessionKey));
};

const lastRunKey = (conversationId: string) => `aw.kernel.lastrun.${conversationId}`;

const storeLastRun = (conversationId: string, runId: string) => {
    if (typeof window === 'undefined') return;
    writeOwnerScopedItem(lastRunKey(conversationId), runId);
};

const readLastRun = (conversationId: string): string | null => {
    if (typeof window === 'undefined') return null;
    return readOwnerScopedItem(lastRunKey(conversationId));
};

/** 语义图 JSON 行不应当作为聊天正文展示 */
const looksLikeDiagramJson = (text: string): boolean => {
    const value = text.trim();
    if (!value) return false;
    // 常见前缀快速判断
    if (value.startsWith('{"type":"node"')
        || value.startsWith('{"type":"edge"')
        || value.startsWith('{"type":"done"')
        || value.startsWith('{"type":"drawio_node"')
        || value.startsWith('{"type":"drawio_edge"')
        || value.startsWith('{"type":"drawio_done"')) {
        return true;
    }
    // ADK 非流式聚合文本可能带代码围栏或前后说明：逐行检查语义 JSON
    let sawDiagramLine = false;
    for (const rawLine of value.split('\n')) {
        const line = rawLine.trim().replace(/^```(?:json)?/i, '').replace(/```$/, '').trim();
        if (!line.startsWith('{') || !line.endsWith('}')) continue;
        try {
            const parsed = JSON.parse(line) as { type?: string };
            if (parsed && (parsed.type === 'node' || parsed.type === 'edge' || parsed.type === 'done'
                || parsed.type === 'drawio_node' || parsed.type === 'drawio_edge' || parsed.type === 'drawio_done')) {
                sawDiagramLine = true;
            } else {
                // 只要出现一条非图 JSON，说明是真实正文，不能整体丢弃
                return false;
            }
        } catch {
            return false;
        }
    }
    return sawDiagramLine;
};

/**
 * 从 {"type":"chat"|"user"|"assistant","content":"..."} 中取出自然语言回复。
 *
 * <p>模型经常在 content 里直接写未转义的中文引号（如 {@code "幻觉"}），
 * 导致整段 JSON 不合法；流式片段也可能不完整。因此严格 JSON 解析失败后，
 * 退化到「取 content 冒号后第一个引号 ~ 最后一个引号」的容错提取。</p>
 */
const extractChatAnswer = (text: string): string | null => {
    const value = text.trim();
    if (!value.startsWith('{')) return null;
    try {
        const parsed = JSON.parse(value) as { type?: string; content?: unknown };
        if (
            (parsed.type === 'chat' || parsed.type === 'user' || parsed.type === 'assistant')
            && typeof parsed.content === 'string'
            && parsed.content.trim()
        ) {
            return parsed.content;
        }
    } catch {
        // 继续走容错提取
    }

    if (!/"type"\s*:\s*"(chat|user|assistant)"/.test(value)) return null;
    const keyIndex = value.indexOf('"content"');
    if (keyIndex < 0) return null;
    const colonIndex = value.indexOf(':', keyIndex);
    if (colonIndex < 0) return null;
    const start = value.indexOf('"', colonIndex + 1);
    if (start < 0) return null;
    const end = value.lastIndexOf('"');
    if (end <= start) return null;

    const body = value.slice(start + 1, end);
    return body.replace(/\\(u[0-9a-fA-F]{4}|.)/g, (whole, escaped: string) => {
        if (escaped.length === 5 && escaped[0] === 'u') {
            return String.fromCharCode(Number.parseInt(escaped.slice(1), 16));
        }
        switch (escaped) {
            case 'n': return '\n';
            case 'r': return '\r';
            case 't': return '\t';
            case '"': return '"';
            case '\\': return '\\';
            case '/': return '/';
            default: return escaped;
        }
    });
};

/** 这些 author 只输出机器可读的语义图 JSON，不应把 JSON 片段当成聊天/思考正文 */
const isDiagramAuthor = (author?: string): boolean => (
    author === 'agent_drawer'
    || author === 'agent_reviewer'
    || author === 'agent_ppt_generator'
    || author === 'agent_ppt_reviewer'
);

const phaseForAuthor = (author?: string): StreamEvent['phase'] => {
    switch (author) {
        case 'agent_router':
            return 'answering';
        case 'agent_analyst':
        case 'agent_ppt_analyst':
            return 'analyzing';
        case 'agent_drawer':
            return 'drawing';
        case 'agent_ppt_generator':
            return 'generating';
        case 'agent_reviewer':
        case 'agent_ppt_reviewer':
            return 'reviewing';
        default:
            return 'thinking';
    }
};

interface StreamHandler {
    onEvent: (event: StreamEvent) => void;
    onError: (error: Error) => void;
    onComplete: () => void;
}

export const kernelApi = {
    /** 灰度开关：运行时 window.__ENV / 构建期 NEXT_PUBLIC_KERNEL_DRAWIO=true / localStorage aw.kernel.drawio=1 */
    isDrawioKernelEnabled: (): boolean => {
        if (runtimeEnv.kernelDrawioEnabled) return true;
        if (typeof window === 'undefined') return false;
        try {
            return window.localStorage.getItem('aw.kernel.drawio') === '1';
        } catch {
            return false;
        }
    },

    /** 读取已关联的 conversationId；没有则返回 null */
    peekConversation: (sessionKey: string): string | null => readStoredConversation(sessionKey),

    /** 删除本地记录的 conversationId（会话被删除 / 失效时调用） */
    forgetConversation: (sessionKey: string): void => forgetConversation(sessionKey),

    createConversation: async (agentId: string, title?: string): Promise<KernelConversation> => {
        const response = await fetch(`${KERNEL_BASE}/conversations`, {
            method: 'POST',
            credentials: 'include',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ agentId, title }),
        });
        return handleResponse<KernelConversation>(response);
    },

    ensureConversation: async (sessionKey: string, agentId: string, title?: string): Promise<string> => {
        const existing = readStoredConversation(sessionKey);
        if (existing) return existing;
        const created = await kernelApi.createConversation(agentId, title);
        storeConversation(sessionKey, created.id);
        return created.id;
    },

    appendTurn: async (
        conversationId: string,
        input: string,
        custom?: Pick<KernelChatRequest, 'attachments' | 'customBaseUrl' | 'customApiKey' | 'customCompletionsPath' | 'customModel'>
    ): Promise<KernelTurnCreated> => {
        const response = await fetch(`${KERNEL_BASE}/conversations/${encodeURIComponent(conversationId)}/turns`, {
            method: 'POST',
            credentials: 'include',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                input,
                attachments: custom?.attachments,
                customBaseUrl: custom?.customBaseUrl,
                customApiKey: custom?.customApiKey,
                customCompletionsPath: custom?.customCompletionsPath,
                customModel: custom?.customModel,
            }),
        });
        return handleResponse<KernelTurnCreated>(response);
    },

    startRun: async (runId: string): Promise<KernelRun> => {
        const response = await fetch(`${KERNEL_BASE}/runs/${encodeURIComponent(runId)}/start`, {
            method: 'POST',
            credentials: 'include',
        });
        return handleResponse<KernelRun>(response);
    },

    cancelRun: async (runId: string): Promise<boolean> => {
        try {
            const response = await fetch(`${KERNEL_BASE}/runs/${encodeURIComponent(runId)}/cancel`, {
                method: 'POST',
                credentials: 'include',
            });
            return await handleResponse<boolean>(response);
        } catch {
            return false;
        }
    },

    getRun: async (runId: string): Promise<KernelRun | null> => {
        try {
            const response = await fetch(`${KERNEL_BASE}/runs/${encodeURIComponent(runId)}`, {
                credentials: 'include',
            });
            return await handleResponse<KernelRun>(response);
        } catch {
            return null;
        }
    },

    getRunMetrics: async (runId: string): Promise<KernelRunMetrics | null> => {
        try {
            const response = await fetch(`${KERNEL_BASE}/runs/${encodeURIComponent(runId)}/metrics`, {
                credentials: 'include',
            });
            return await handleResponse<KernelRunMetrics>(response);
        } catch {
            return null;
        }
    },

    /** 会话下每轮 run 的 token / 耗时，前端按 turnId 关联历史版本 */
    listConversationMetrics: async (conversationId: string): Promise<KernelRunMetrics[]> => {
        try {
            const response = await fetch(
                `${KERNEL_BASE}/conversations/${encodeURIComponent(conversationId)}/metrics`,
                { credentials: 'include' }
            );
            return await handleResponse<KernelRunMetrics[]>(response);
        } catch {
            return [];
        }
    },

    listArtifacts: async (conversationId: string, limit = 20): Promise<KernelArtifact[]> => {
        try {
            const response = await fetch(
                `${KERNEL_BASE}/conversations/${encodeURIComponent(conversationId)}/artifacts?limit=${limit}`,
                { credentials: 'include' }
            );
            return await handleResponse<KernelArtifact[]>(response);
        } catch {
            return [];
        }
    },

    getArtifactContent: async (artifactId: string): Promise<string | null> => {
        try {
            const response = await fetch(`${KERNEL_BASE}/artifacts/${encodeURIComponent(artifactId)}/content`, {
                credentials: 'include',
            });
            if (response.status === 401) {
                await throwHttpError(response);
            }
            if (!response.ok) return null;
            return await response.text();
        } catch {
            return null;
        }
    },

    /**
     * 把内核 SSE 事件翻译成旧页面可以直接消费的 StreamEvent。
     *
     * <p>调用方拿到 AbortController 后可以随时取消；取消会终止 SSE 并请求服务端取消 run。</p>
     */
    chatStream: (request: KernelChatRequest, handler: StreamHandler): AbortController => {
        const controller = new AbortController() as AbortController & { cancelRun?: () => void };
        let runId: string | null = null;
        let completed = false;

        const finish = () => {
            if (completed) return;
            completed = true;
            handler.onComplete();
        };

        const fail = (error: Error) => {
            if (controller.signal.aborted) {
                finish();
                return;
            }
            if (completed) return;
            completed = true;
            handler.onError(error);
        };

        void (async () => {
            try {
                const conversationId = await kernelApi.ensureConversation(
                    request.sessionKey, request.agentId, request.message.slice(0, 60)
                );
                let created: KernelTurnCreated;
                try {
                    created = await kernelApi.appendTurn(conversationId, request.message, request);
                } catch (error) {
                    // 会话被删除 / 换了账号：重建一次再试
                    if (String((error as Error).message).includes('会话不存在')) {
                        forgetConversation(request.sessionKey);
                        const rebuilt = await kernelApi.ensureConversation(
                            request.sessionKey, request.agentId, request.message.slice(0, 60)
                        );
                        created = await kernelApi.appendTurn(rebuilt, request.message, request);
                    } else {
                        throw error;
                    }
                }

                runId = created.run.id;
                storeLastRun(created.turn.conversationId, runId);

                // 先启动执行，再订阅事件：SSE 会从 seq=1 回放，不会丢事件
                const startPromise = kernelApi.startRun(runId).catch((error) => {
                    // 启动失败必须显式报错，不能因 abort 被当成「正常完成」
                    if (!completed) {
                        completed = true;
                        handler.onError(error instanceof Error ? error : new Error(String(error)));
                    }
                    controller.abort();
                });

                await consumeRun(conversationId, runId, controller, handler);
                void startPromise;
                finish();
            } catch (error) {
                fail(error instanceof Error ? error : new Error(String(error)));
            }
        })();

        controller.signal.addEventListener('abort', () => {
            // 只停止读取事件流，不取消服务端 run：
            // 页面刷新 / 关闭时浏览器也会 abort fetch，若在这里 cancel 会误杀正在执行的任务。
            completed = true;
        });
        controller.cancelRun = () => {
            if (runId) void kernelApi.cancelRun(runId);
        };

        return controller;
    },

    /**
     * 刷新 / 断线后恢复：如果最近一次 run 仍在执行，则从 fromSeq 续传；
     * 已经结束则回放事件并补发产物。
     */
    resumeLastRun: async (sessionKey: string, handler: StreamHandler): Promise<AbortController | null> => {
        const conversationId = readStoredConversation(sessionKey);
        if (!conversationId) return null;
        const runId = readLastRun(conversationId);
        if (!runId) return null;
        const run = await kernelApi.getRun(runId);
        if (!run) return null;
        // 只续传仍在执行的 run；已结束的成果由会话持久化的 drawIoXml 恢复
        if (run.status !== 'RUNNING') return null;

        const controller = new AbortController() as AbortController & { cancelRun?: () => void };
        let completed = false;
        const finish = () => {
            if (completed) return;
            completed = true;
            handler.onComplete();
        };
        controller.signal.addEventListener('abort', () => { completed = true; });
        controller.cancelRun = () => kernelApi.cancelRun(runId);

        void (async () => {
            try {
                await consumeRun(conversationId, runId, controller, handler);
                finish();
            } catch (error) {
                if (!completed && !controller.signal.aborted) {
                    completed = true;
                    handler.onError(error instanceof Error ? error : new Error(String(error)));
                }
            }
        })();
        return controller;
    },
};

/**
 * 读取 SSE 直到 run 结束。网络断开且 run 仍在执行时自动续传（最多约 30s 退避）。
 */
async function consumeRun(
    conversationId: string,
    runId: string,
    controller: AbortController,
    handler: StreamHandler
): Promise<void> {
    let lastSeq = 0;
    let retryDelay = 1000;
    let waited = 0;
    const state: RunTextState = {
        textBuffers: new Map(),
        textOrder: [],
        thoughtBuffer: '',
        artifactSeen: false,
        failed: false,
        finalized: false,
    };

    // 流结束（或 run 进入终态）后补一次正文：ADK 的 text.delta 是增量片段，
    // 不能把某个 partial=false 的片段当成最终全文。没有产物时，取最后一个
    // 非语义图 JSON 的作者文本作为 Agent 回复，保证「无文件产出也有文字」。
    const finalizeAnswer = () => {
        if (state.finalized) return;
        state.finalized = true;
        // 失败/取消已经由 error chunk 展示给用户，不能再被最后一段模型文本覆盖
        if (state.failed) return;
        if (state.artifactSeen) return;

        // 优先找显式的 chat/user JSON（知识问答、澄清问题），
        // 它可能来自 analyst，而最后一段文本是 drawer/reviewer 的语义图。
        let answer = '';
        for (let i = 0; i < state.textOrder.length; i += 1) {
            const chat = extractChatAnswer(state.textBuffers.get(state.textOrder[i]) || '');
            if (chat) answer = chat;
        }
        if (!answer.trim()) {
            for (let i = state.textOrder.length - 1; i >= 0; i -= 1) {
                const text = state.textBuffers.get(state.textOrder[i]) || '';
                if (text.trim() && !looksLikeDiagramJson(text)) {
                    answer = extractChatAnswer(text) || text;
                    break;
                }
            }
        }
        if (!answer.trim() && state.thoughtBuffer.trim()) {
            answer = extractChatAnswer(state.thoughtBuffer) || state.thoughtBuffer;
        }
        if (answer.trim()) {
            handler.onEvent({ phase: 'done', chunk: { type: 'user', content: answer } });
        }
    };

    while (!controller.signal.aborted) {
        let response: globalThis.Response;
        try {
            const headers: Record<string, string> = { Accept: 'text/event-stream' };
            if (lastSeq > 0) headers['Last-Event-ID'] = String(lastSeq);
            response = await fetch(
                `${KERNEL_BASE}/runs/${encodeURIComponent(runId)}/events/stream?fromSeq=${lastSeq + 1}`,
                { credentials: 'include', headers, signal: controller.signal }
            );
        } catch (error) {
            if (controller.signal.aborted) return;
            if (waited >= 30_000) throw error;
            await sleep(retryDelay);
            waited += retryDelay;
            retryDelay = Math.min(retryDelay * 2, 8000);
            continue;
        }

        if (!response.ok || !response.body) {
            if (response.status === 401) {
                await throwHttpError(response);
            }
            const text = await response.text().catch(() => '');
            throw new Error(`事件流连接失败: ${response.status} ${text}`);
        }
        waited = 0;
        retryDelay = 1000;

        const result = await readSse(response.body, controller, async (frame) => {
            if (frame.id) {
                const parsed = Number(frame.id);
                if (!Number.isNaN(parsed)) lastSeq = parsed;
            }
            await handleRawEvent(frame.event, frame.data, handler, state);
        });

        if (result === 'aborted') return;
        // 服务端在 run 结束后主动关闭流；再查一次状态确认
        const run = await kernelApi.getRun(runId);
        if (!run || run.status !== 'RUNNING') {
            finalizeAnswer();
            return;
        }

        if (waited >= 30_000) {
            throw new Error('连接中断超过 30 秒，已停止重连');
        }
        await sleep(retryDelay);
        waited += retryDelay;
        retryDelay = Math.min(retryDelay * 2, 8000);
    }
}

interface SseFrame {
    id?: string;
    event?: string;
    data: string;
}

async function readSse(
    body: ReadableStream<Uint8Array>,
    controller: AbortController,
    onFrame: (frame: SseFrame) => Promise<void> | void
): Promise<'closed' | 'aborted'> {
    const reader = body.getReader();
    const decoder = new TextDecoder();
    let buffer = '';
    try {
        while (true) {
            const { done, value } = await reader.read();
            if (done) break;
            buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');
            let boundary = buffer.indexOf('\n\n');
            while (boundary >= 0) {
                const raw = buffer.slice(0, boundary);
                buffer = buffer.slice(boundary + 2);
                const frame = parseFrame(raw);
                if (frame) await onFrame(frame);
                boundary = buffer.indexOf('\n\n');
            }
        }
        if (buffer.trim()) {
            const frame = parseFrame(buffer);
            if (frame) await onFrame(frame);
        }
        return controller.signal.aborted ? 'aborted' : 'closed';
    } catch (error) {
        if (controller.signal.aborted) return 'aborted';
        throw error;
    } finally {
        try { reader.releaseLock(); } catch { /* ignore */ }
    }
}

function parseFrame(raw: string): SseFrame | null {
    if (!raw || raw.startsWith(':')) return null;
    let id: string | undefined;
    let event: string | undefined;
    const data: string[] = [];
    for (const line of raw.split('\n')) {
        if (line.startsWith('id:')) id = line.slice(3).trim();
        else if (line.startsWith('event:')) event = line.slice(6).trim();
        else if (line.startsWith('data:')) data.push(line.slice(5).trimStart());
    }
    if (data.length === 0) return null;
    return { id, event, data: data.join('\n') };
}

interface RunTextState {
    /** 按 author 累积 text.delta，ADK 返回的是增量片段而不是完整文本 */
    textBuffers: Map<string, string>;
    /** author 首次出现的顺序，finalize 时从后往前找最后一个正文作者 */
    textOrder: string[];
    /** 真正的思考（part.thought）累积，用于无正文时兜底 */
    thoughtBuffer: string;
    artifactSeen: boolean;
    /** 是否已经收到 runtime.error / run.failed，用于避免失败信息被后续文本覆盖 */
    failed: boolean;
    finalized: boolean;
}

async function handleRawEvent(
    type: string | undefined,
    rawData: string,
    handler: StreamHandler,
    state: RunTextState
): Promise<void> {
    let payload: Record<string, unknown> = {};
    try {
        payload = rawData ? JSON.parse(rawData) : {};
    } catch {
        payload = {};
    }
    const author = typeof payload.author === 'string' ? payload.author : undefined;
    const phase = phaseForAuthor(author);

    switch (type) {
        case 'run.started':
            handler.onEvent({ phase: 'thinking', chunk: { type: 'status', content: '开始执行' } });
            break;
        case 'text.delta': {
            const content = typeof payload.content === 'string' ? payload.content : '';
            if (!content.trim()) break;
            const partial = payload.partial !== false;
            const key = author || '';
            if (!state.textBuffers.has(key)) state.textOrder.push(key);
            const existing = state.textBuffers.get(key) || '';

            // ADK 的流式适配器会先逐片发 partial=true 增量，最后再补一个 partial=false
            // 的「聚合全文」。两者是同一段文本，若都拼进缓冲，最终正文会整段重复
            // （例如「…私有知识。…私有知识。」）。因此：已有 partial 增量时，聚合事件
            // 只当作落库副本忽略；只有在完全没有增量（部分模型只回聚合）时才用它兜底。
            if (!partial) {
                if (!existing) state.textBuffers.set(key, content);
                break;
            }
            const buffer = existing + content;
            state.textBuffers.set(key, buffer);

            // 绘图/审查 agent 只输出语义图 JSON，交给 artifact.created 生成成果卡片；
            // 若把逐行 JSON 当成 token 推到前端，思考过程会被大量 JSON 片段刷屏并「截断」。
            if (isDiagramAuthor(author)) break;
            // 语义图 JSON 由 artifact.created 统一转成成果卡片，不进入正文/思考
            if (looksLikeDiagramJson(buffer)) break;
            // JSON（如 {"type":"user",...} 追问）等完整后再作为正文输出，避免半截 JSON 刷屏
            const trimmed = buffer.trimStart();
            if (trimmed.startsWith('{') || trimmed.startsWith('```')) break;
            // 分析师在「绘图意图」下的输出是内部绘图需求分析，不是给用户的回答；
            // 直接流出去会让对话里出现一段与图表无关的「设计思路」文本。
            // 只有明确的 chat/user JSON（知识问答 / 追问）才作为正文，绘图分析一律不显示。
            if (author === 'agent_analyst' || author === 'agent_ppt_analyst') break;
            // 入口/分诊智能体的纯文本就是最终回答，但它必须走 finalizeAnswer
            // 统一作为 user 正文补发（只进主气泡），避免同时刷进「思考过程」。
            if (author === 'agent_router') break;
            handler.onEvent({ phase, chunk: { type: 'token', content } });
            break;
        }
        case 'text.thought': {
            const content = typeof payload.content === 'string' ? payload.content : '';
            if (!content) break;
            // 与 text.delta 同理：聚合事件（partial=false）携带的是同一段思考全文，
            // 已有增量时忽略，否则「思考过程」会整段重复。
            if (payload.partial === false && state.thoughtBuffer) break;
            state.thoughtBuffer += content;
            if (!looksLikeDiagramJson(content)) {
                handler.onEvent({ phase, chunk: { type: 'thought', content } });
            }
            break;
        }
        case 'tool.call': {
            const name = typeof payload.name === 'string' ? payload.name : '工具';
            handler.onEvent({ phase, chunk: { type: 'status', content: `🔧 调用 ${name}` } });
            break;
        }
        case 'tool.result': {
            const name = typeof payload.name === 'string' ? payload.name : '工具';
            handler.onEvent({ phase, chunk: { type: 'status', content: `✅ ${name} 完成` } });
            break;
        }
        case 'agent.transfer': {
            const to = typeof payload.to === 'string' ? payload.to : '';
            if (to) {
                handler.onEvent({ phase: phaseForAuthor(to), chunk: { type: 'status', content: `➡️ 转交 ${to}` } });
            }
            break;
        }
        case 'artifact.created': {
            const artifactId = typeof payload.artifactId === 'string' ? payload.artifactId : '';
            const version = typeof payload.version === 'number' ? payload.version : undefined;
            const nodeCount = typeof payload.nodeCount === 'number' ? payload.nodeCount : undefined;
            const edgeCount = typeof payload.edgeCount === 'number' ? payload.edgeCount : undefined;
            const turnId = typeof payload.turnId === 'string' ? payload.turnId : undefined;
            const title = typeof payload.title === 'string' && payload.title.trim()
                ? payload.title.trim()
                : undefined;
            if (!artifactId) break;
            state.artifactSeen = true;
            const content = await kernelApi.getArtifactContent(artifactId);
            if (content) {
                handler.onEvent({
                    phase: 'drawing',
                    chunk: { type: 'drawio_done', content, artifactId, version, nodeCount, edgeCount, turnId, title },
                });
            }
            break;
        }
        case 'runtime.error': {
            const message = typeof payload.message === 'string' ? payload.message : '运行时错误';
            state.failed = true;
            handler.onEvent({ phase: 'error', chunk: { type: 'error', content: message } });
            break;
        }
        case 'run.failed': {
            const code = typeof payload.errorCode === 'string' ? payload.errorCode : 'RUN_FAILED';
            const message = typeof payload.message === 'string' && payload.message ? payload.message : null;
            state.failed = true;
            // 稳定 code 用于埋点/分支；message 面向用户
            handler.onEvent({
                phase: 'error',
                chunk: { type: 'error', content: message ? `${message}（${code}）` : `运行失败：${code}` },
            });
            break;
        }
        case 'run.cancelled':
            handler.onEvent({ phase: 'done', chunk: { type: 'done' } });
            break;
        case 'run.completed':
            handler.onEvent({ phase: 'done', chunk: { type: 'done' } });
            break;
        default:
            break;
    }
}

function sleep(ms: number): Promise<void> {
    return new Promise((resolve) => setTimeout(resolve, ms));
}
