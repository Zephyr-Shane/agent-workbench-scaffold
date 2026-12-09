package cn.szenith.ai.trigger.http;

import cn.szenith.ai.domain.platform.model.AgentEvent;
import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.model.Run;
import cn.szenith.ai.domain.platform.service.RunService;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 运行事件 SSE 流：先回放 {@code fromSeq} 之后的事件，再持续推送新增事件。
 *
 * <p>事件 id 使用 {@code seq}，客户端断线后带 {@code Last-Event-ID} 重连即可续传；
 * 每 15 秒发送一次注释心跳，避免网关提前断流。</p>
 */
@Component
public class RunEventStreamer {

    private static final long POLL_MILLIS = 500L;
    private static final long HEARTBEAT_MILLIS = 15_000L;

    private final RunService runService;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "run-event-streamer");
        thread.setDaemon(true);
        return thread;
    });

    public RunEventStreamer(RunService runService) {
        this.runService = runService;
    }

    public SseEmitter stream(String workspaceId, String runId, long fromSeq) {
        SseEmitter emitter = new SseEmitter(0L);
        AtomicLong cursor = new AtomicLong(Math.max(fromSeq, 1L));
        AtomicLong lastSentAt = new AtomicLong(System.currentTimeMillis());

        ScheduledFuture<?> task = scheduler.scheduleWithFixedDelay(() -> {
            try {
                List<AgentEvent> events = runService.events(workspaceId, runId, cursor.get(), 200);
                for (AgentEvent event : events) {
                    emitter.send(SseEmitter.event()
                            .id(String.valueOf(event.getSeq()))
                            .name(event.getType())
                            .data(event.getPayloadJson() == null ? "{}" : event.getPayloadJson()));
                    cursor.set(event.getSeq() + 1);
                    lastSentAt.set(System.currentTimeMillis());
                }

                Run run = runService.get(workspaceId, runId);
                boolean terminal = run == null || !KernelStatus.RUNNING.equals(run.getStatus());
                if (terminal && events.isEmpty()) {
                    emitter.complete();
                    throw new StreamClosed();
                }

                long now = System.currentTimeMillis();
                if (now - lastSentAt.get() >= HEARTBEAT_MILLIS) {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                    lastSentAt.set(now);
                }
            } catch (StreamClosed e) {
                // 正常结束，交给下面的 finally 清理
            } catch (IOException | IllegalStateException e) {
                // 客户端断开或 emitter 已关闭
                try {
                    emitter.completeWithError(e);
                } catch (Exception ignored) {
                    // emitter 可能已经结束
                }
                throw new StreamClosed();
            } catch (Exception e) {
                try {
                    emitter.completeWithError(e);
                } catch (Exception ignored) {
                    // emitter 可能已经结束
                }
                throw new StreamClosed();
            }
        }, 0L, POLL_MILLIS, TimeUnit.MILLISECONDS);

        emitter.onCompletion(() -> task.cancel(false));
        emitter.onTimeout(() -> task.cancel(false));
        emitter.onError(error -> task.cancel(false));
        return emitter;
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }

    /** 内部信号：用于跳出周期任务，不向客户端暴露。 */
    private static final class StreamClosed extends RuntimeException {
        private StreamClosed() {
            super(null, null, false, false);
        }
    }
}
