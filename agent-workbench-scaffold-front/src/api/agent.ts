import { API_CONFIG } from '@/config/api-config';
import { throwHttpError } from '@/api/http';
import { 
    Response, 
    AiAgentConfigResponseDTO, 
    CreateSessionResponseDTO, 
    ChatRequestDTO,
    ChatResponseDTO 
} from '@/types/api';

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

// Types for streaming drawio events
export interface DrawioNodeChunk {
    type: 'drawio_node';
    id: string;
    label: string;
    xml: string;
}

export interface DrawioEdgeChunk {
    type: 'drawio_edge';
    id: string;
    label: string;
    source: string;
    target: string;
    xml: string;
}

export interface DrawioDoneChunk {
    type: 'drawio_done';
    content: string;
    /** P3 内核产物 id（旧链路没有该字段） */
    artifactId?: string;
    /** P3 内核产物版本（同一会话内递增） */
    version?: number;
    /** 服务端统计的节点 / 连线数（旧链路没有） */
    nodeCount?: number;
    edgeCount?: number;
    /** 本轮 turn id（P3 内核链路），用于历史记录精确关联 */
    turnId?: string;
    /** 模型给整张图起的标题，用于成果卡片 / 历史列表 */
    title?: string;
}

export interface DrawioLegacyChunk {
    type: 'drawio';
    content: string;
}

export interface StatusChunk {
    type: 'status';
    content: string;
}

export interface ErrorChunk {
    type: 'error';
    content: string;
}

export interface UserChunk {
    type: 'user';
    content: string;
}

export interface DoneChunk {
    type: 'done';
    /** 服务端权威落库的资产快照 id（本轮没有产出时为空） */
    assetId?: number;
    /** P3 内核产物 id / 版本（新链路使用；旧链路为空） */
    artifactId?: string;
    version?: number;
}

/** 后端回传权威 sessionId（原会话失效被重建时使用） */
export interface SessionChunk {
    type: 'session';
    content: string;
}

// PPT streaming chunks
export interface PptSlideChunk {
    type: 'ppt_slide';
    /** 单页 PPT 结构由后端决定，前端只做宽松解析 */
    slide: Record<string, unknown>;
    title?: string;
    slideIndex?: number;
}

export interface PptDoneChunk {
    type: 'ppt_done';
    title?: string;
    totalSlides?: number;
}

export interface PptRawChunk {
    type: 'ppt_raw';
    raw: string;
}

export interface TokenChunk {
    type: 'token';
    content: string;
}

/** 单次模型调用的真实 token 用量（上下文占比用 promptTokens，取本轮最大值） */
export interface UsageChunk {
    type: 'usage';
    promptTokens?: number;
    candidatesTokens?: number;
    totalTokens?: number;
    /** 产生该用量的 agent 名（analyst/drawer/reviewer），便于排查 */
    author?: string;
}

/** 模型思考片段：与 status 分开，前端按增量拼接，不插入额外换行 */
export interface ThoughtChunk {
    type: 'thought';
    content: string;
}

export type StreamChunk = DrawioNodeChunk | DrawioEdgeChunk | DrawioDoneChunk | DrawioLegacyChunk | StatusChunk | ErrorChunk | UserChunk | DoneChunk | SessionChunk | PptSlideChunk | PptDoneChunk | PptRawChunk | TokenChunk | ThoughtChunk | UsageChunk;

export interface StreamEvent {
    phase: 'answering' | 'analyzing' | 'drawing' | 'reviewing' | 'thinking' | 'error' | 'done' | 'generating' | 'session' | 'usage';
    chunk: StreamChunk;
}

export type StreamEventCallback = (event: StreamEvent) => void;

export const agentApi = {
    /**
     * Query AI Agent Config List
     * Path: /api/v1/query_ai_agent_config_list
     */
    queryAiAgentConfigList: async (): Promise<Response<AiAgentConfigResponseDTO[]>> => {
        const response = await fetch(`${API_CONFIG.BASE_URL}/query_ai_agent_config_list`, {
            method: 'GET',
            credentials: 'include',
            headers: {
                'Content-Type': 'application/json',
            },
        });
        return handleResponse<AiAgentConfigResponseDTO[]>(response);
    },

    /**
     * Create Session
     * Path: /api/v1/create_session
     */
    createSession: async (agentId: string, userId: string): Promise<Response<CreateSessionResponseDTO>> => {
        const response = await fetch(`${API_CONFIG.BASE_URL}/create_session`, {
            method: 'POST',
            credentials: 'include',
            headers: {
                'Content-Type': 'application/json',
            },
            body: JSON.stringify({ agentId, userId }),
        });
        return handleResponse<CreateSessionResponseDTO>(response);
    },

    /**
     * Chat (blocking)
     * Path: /api/v1/chat
     */
    chat: async (data: ChatRequestDTO): Promise<Response<ChatResponseDTO>> => {
        const response = await fetch(`${API_CONFIG.BASE_URL}/chat`, {
            method: 'POST',
            credentials: 'include',
            headers: {
                'Content-Type': 'application/json',
            },
            body: JSON.stringify(data),
        });
        return handleResponse<ChatResponseDTO>(response);
    },

    /**
     * Chat Stream (SSE-like streaming)
     * Path: /api/v1/chat_stream
     * Receives structured drawio events: nodes, edges, and final XML
     * Uses ReadableStream to process server-sent events line by line
     */
    chatStream: async (
        data: ChatRequestDTO,
        onEvent: StreamEventCallback,
        onError: (error: Error) => void,
        onComplete: () => void
    ): Promise<AbortController> => {
        const controller = new AbortController();

        try {
            const response = await fetch(`${API_CONFIG.BASE_URL}/chat_stream`, {
                method: 'POST',
                credentials: 'include',
                headers: {
                    'Content-Type': 'application/json',
                },
                body: JSON.stringify(data),
                signal: controller.signal,
            });

            if (!response.ok) {
                await throwHttpError(response);
            }

            const reader = response.body!.getReader();
            const decoder = new TextDecoder();
            let buffer = '';

            const processStream = async () => {
                try {
                    while (true) {
                        const { done, value } = await reader.read();
                        if (done) break;

                        buffer += decoder.decode(value, { stream: true });

                        // Process complete lines
                        const lines = buffer.split('\n');
                        buffer = lines.pop() || ''; // Keep incomplete line in buffer

                        for (const line of lines) {
                            const trimmed = line.trim();
                            if (!trimmed) continue;

                            try {
                                const event: StreamEvent = JSON.parse(trimmed);
                                onEvent(event);
                            } catch (parseErr) {
                                // If JSON parse fails, treat as raw status text
                                console.warn('Failed to parse stream event:', trimmed, parseErr);
                            }
                        }
                    }

                    // Process any remaining buffer
                    if (buffer.trim()) {
                        try {
                            const event: StreamEvent = JSON.parse(buffer.trim());
                            onEvent(event);
                        } catch {}
                    }

                    // Only call onComplete if we didn't abort
                    if (!controller.signal.aborted) {
                        onComplete();
                    }
                } catch (err: unknown) {
                    if (err instanceof DOMException && err.name === 'AbortError') {
                        // User cancelled, no error, but call complete to cleanup UI state
                        onComplete();
                        return;
                    }
                    onError(err instanceof Error ? err : new Error(String(err)));
                }
            };

            processStream();
        } catch (err: unknown) {
            if (!(err instanceof DOMException && err.name === 'AbortError')) {
                onError(err instanceof Error ? err : new Error(String(err)));
            }
        }

        return controller;
    }
};
