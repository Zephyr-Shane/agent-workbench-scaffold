package cn.szenith.ai.domain.packs.drawio.runtime;

import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.runtime.AgentRuntime;
import cn.szenith.ai.domain.platform.runtime.RuntimeEvent;
import cn.szenith.ai.domain.platform.runtime.RuntimeRequest;
import io.reactivex.rxjava3.core.Flowable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本地演示用运行时：不调用任何模型，按语义图协议逐行输出固定示例，
 * 用于在没有 API Key 的环境中验证 SSE、校验、布局、XML 生成与版本落库。
 *
 * <p>生产环境不应启用。通过 {@code platform.drawio.runtime=demo} 打开。</p>
 */
public class ScriptedSemanticRuntime implements AgentRuntime {

    private final long delayMillis;

    public ScriptedSemanticRuntime() {
        this(0L);
    }

    public ScriptedSemanticRuntime(long delayMillis) {
        this.delayMillis = delayMillis;
    }

    private static final String[] SCRIPT = {
            "{\"type\":\"node\",\"id\":\"2\",\"label\":\"用户发起请求\",\"shape\":\"ellipse\"}",
            "{\"type\":\"node\",\"id\":\"3\",\"label\":\"是否已登录\",\"shape\":\"diamond\"}",
            "{\"type\":\"node\",\"id\":\"4\",\"label\":\"登录页\",\"shape\":\"rect\"}",
            "{\"type\":\"node\",\"id\":\"5\",\"label\":\"业务首页\",\"shape\":\"rounded\"}",
            "{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"2\",\"to\":\"3\"}",
            "{\"type\":\"edge\",\"id\":\"e2\",\"from\":\"3\",\"to\":\"4\",\"label\":\"否\"}",
            "{\"type\":\"edge\",\"id\":\"e3\",\"from\":\"3\",\"to\":\"5\",\"label\":\"是\"}",
            "{\"type\":\"edge\",\"id\":\"e4\",\"from\":\"4\",\"to\":\"5\",\"label\":\"登录成功\"}",
            "{\"type\":\"done\"}"
    };

    @Override
    public String name() {
        return "scripted-demo";
    }

    @Override
    public Flowable<RuntimeEvent> run(RuntimeRequest request) {
        return Flowable.create(emitter -> {
            // 必须在独立线程上按节奏发射：如果直接在 create 的订阅线程里 sleep，
            // 下游 block 迭代器要等整个序列生成完才能拿到第一个事件，SSE 便无法逐帧推送。
            Thread worker = new Thread(() -> {
                Map<String, Object> started = new LinkedHashMap<>();
                started.put("agentId", request.getAgentId() == null ? "" : request.getAgentId());
                started.put("input", request.getInput() == null ? "" : request.getInput());
                emitter.onNext(event(KernelStatus.EVENT_RUN_STARTED, started));

                for (String line : SCRIPT) {
                    if (delayMillis > 0) {
                        try {
                            Thread.sleep(delayMillis);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    if (emitter.isCancelled()) {
                        return;
                    }
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("content", line + "\n");
                    payload.put("partial", true);
                    payload.put("author", "agent_drawer");
                    emitter.onNext(event(KernelStatus.EVENT_TEXT_DELTA, payload));
                }

                if (emitter.isCancelled()) {
                    return;
                }
                Map<String, Object> usage = new LinkedHashMap<>();
                usage.put("totalTokens", 0);
                emitter.onNext(event(KernelStatus.EVENT_USAGE, usage));
                emitter.onNext(event(KernelStatus.EVENT_RUN_COMPLETED, Map.of("status", "ok")));
                emitter.onComplete();
            }, "scripted-semantic-runtime");
            worker.setDaemon(true);
            emitter.setCancellable(worker::interrupt);
            worker.start();
        }, io.reactivex.rxjava3.core.BackpressureStrategy.BUFFER);
    }

    private RuntimeEvent event(String type, Map<String, Object> payload) {
        return RuntimeEvent.builder().type(type).payload(payload).build();
    }
}
