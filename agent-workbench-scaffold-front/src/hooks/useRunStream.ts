import { useCallback, useRef } from 'react';
import { kernelApi, type KernelChatRequest } from '@/api/kernel';
import type { StreamEvent } from '@/api/agent';

export interface RunStreamHandlers {
    onEvent: (event: StreamEvent) => void;
    onError: (error: Error) => void;
    onComplete: () => void;
}

/**
 * 内核 run 事件流适配层。
 *
 * <p>页面只依赖 {@link StreamEvent}，不需要感知 SSE 续传、Last-Event-ID 或
 * run 生命周期；取消时统一调用服务端 cancel，避免模型请求继续消耗额度。</p>
 */
export function useRunStream() {
    const controllerRef = useRef<AbortController | null>(null);

    const start = useCallback((request: KernelChatRequest, handlers: RunStreamHandlers) => {
        controllerRef.current?.abort();
        const controller = kernelApi.chatStream(request, handlers);
        controllerRef.current = controller;
        return controller;
    }, []);

    const resume = useCallback(async (sessionKey: string, handlers: RunStreamHandlers) => {
        const controller = await kernelApi.resumeLastRun(sessionKey, handlers);
        if (controller) controllerRef.current = controller;
        return controller;
    }, []);

    const stop = useCallback(() => {
        const controller = controllerRef.current as (AbortController & { cancelRun?: () => void }) | null;
        controller?.cancelRun?.();
        controller?.abort();
        controllerRef.current = null;
    }, []);

    return { start, resume, stop };
}
