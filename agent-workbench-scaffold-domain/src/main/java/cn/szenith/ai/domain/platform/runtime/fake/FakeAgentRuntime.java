package cn.szenith.ai.domain.platform.runtime.fake;

import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.runtime.AgentRuntime;
import cn.szenith.ai.domain.platform.runtime.RuntimeEvent;
import cn.szenith.ai.domain.platform.runtime.RuntimeRequest;
import io.reactivex.rxjava3.core.Flowable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内核正确性验证用的假运行时。
 *
 * <p>不依赖任何模型，固定产出：started → 2 个文本增量 → 1 个产物 → completed。
 * 用于验证事件顺序、重放、产物落库与断线续传。</p>
 */
public class FakeAgentRuntime implements AgentRuntime {

    public static final String NAME = "fake";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Flowable<RuntimeEvent> run(RuntimeRequest request) {
        return Flowable.create(emitter -> {
            emitter.onNext(event(KernelStatus.EVENT_RUN_STARTED, Map.of(
                    "agentId", request.getAgentId() == null ? "" : request.getAgentId(),
                    "input", request.getInput() == null ? "" : request.getInput())));

            emitter.onNext(event(KernelStatus.EVENT_TEXT_DELTA, Map.of(
                    "content", "已分析需求：")));
            emitter.onNext(event(KernelStatus.EVENT_TEXT_DELTA, Map.of(
                    "content", "生成一张最小示例图。")));

            Map<String, Object> artifact = new LinkedHashMap<>();
            artifact.put("type", "drawio_xml");
            artifact.put("summary", "Fake 产物");
            artifact.put("content", "<mxfile><diagram name=\"fake\"><mxGraphModel><root>"
                    + "<mxCell id=\"0\"/><mxCell id=\"1\" parent=\"0\"/>"
                    + "</root></mxGraphModel></diagram></mxfile>");
            emitter.onNext(event(KernelStatus.EVENT_ARTIFACT_CREATED, artifact));

            emitter.onNext(event(KernelStatus.EVENT_RUN_COMPLETED, Map.of("status", "ok")));
            emitter.onComplete();
        }, io.reactivex.rxjava3.core.BackpressureStrategy.BUFFER);
    }

    private RuntimeEvent event(String type, Map<String, Object> payload) {
        return RuntimeEvent.builder().type(type).payload(payload).build();
    }
}
