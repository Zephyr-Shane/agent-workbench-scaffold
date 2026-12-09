package cn.szenith.ai.domain.packs.drawio.runtime;

import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.runtime.AgentRuntime;
import cn.szenith.ai.domain.platform.runtime.RuntimeEvent;
import cn.szenith.ai.domain.platform.runtime.RuntimeRequest;
import io.reactivex.rxjava3.core.Flowable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DrawioRuntimeTest {

    @Test
    void convertsAccumulatedModelTextIntoArtifact() {
        String output = String.join("\n",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"开始\",\"shape\":\"ellipse\"}",
                "{\"type\":\"node\",\"id\":\"3\",\"label\":\"处理\"}",
                "{\"type\":\"edge\",\"from\":\"2\",\"to\":\"3\",\"label\":\"下一步\"}",
                "{\"type\":\"done\",\"title\":\"登录流程图\"}");
        AgentRuntime delegate = delegate(output);
        DrawioRuntime runtime = new DrawioRuntime(delegate);

        List<RuntimeEvent> events = runtime.run(request()).toList().blockingGet();

        List<String> types = events.stream().map(RuntimeEvent::getType).toList();
        assertTrue(types.contains(KernelStatus.EVENT_ARTIFACT_CREATED));
        assertEquals(KernelStatus.EVENT_RUN_COMPLETED, types.get(types.size() - 1));
        assertTrue(types.indexOf(KernelStatus.EVENT_ARTIFACT_CREATED)
                < types.indexOf(KernelStatus.EVENT_RUN_COMPLETED));

        RuntimeEvent artifact = events.stream()
                .filter(e -> KernelStatus.EVENT_ARTIFACT_CREATED.equals(e.getType()))
                .findFirst()
                .orElseThrow();
        assertEquals("drawio_xml", artifact.getPayload().get("type"));
        assertEquals(2, artifact.getPayload().get("nodeCount"));
        assertEquals(1, artifact.getPayload().get("edgeCount"));
        assertEquals("登录流程图", artifact.getPayload().get("title"));
        assertTrue(String.valueOf(artifact.getPayload().get("content")).contains("<mxfile"));
        assertTrue(String.valueOf(artifact.getPayload().get("content")).contains("name=\"登录流程图\""));
    }

    @Test
    void emitsCompactGraphStateDeltaForL2Memory() {
        String output = String.join("\n",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"开始\",\"shape\":\"ellipse\"}",
                "{\"type\":\"node\",\"id\":\"3\",\"label\":\"处理\"}",
                "{\"type\":\"edge\",\"from\":\"2\",\"to\":\"3\",\"label\":\"下一步\"}",
                "{\"type\":\"done\"}");
        List<RuntimeEvent> events = new DrawioRuntime(delegate(output)).run(request()).toList().blockingGet();

        RuntimeEvent delta = events.stream()
                .filter(e -> KernelStatus.EVENT_STATE_DELTA.equals(e.getType()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少 state.delta 事件"));
        @SuppressWarnings("unchecked")
        Map<String, Object> graph = (Map<String, Object>) delta.getPayload().get("graph");
        assertEquals(2, ((List<?>) graph.get("nodes")).size());
        assertEquals(1, ((List<?>) graph.get("edges")).size());
        // 只带语义，不带 XML / 坐标
        assertTrue(!String.valueOf(delta.getPayload()).contains("mxCell"));
        assertTrue(!String.valueOf(delta.getPayload()).contains("mxGeometry"));
    }

    @Test
    void clarificationWithoutNodesCompletesWithoutArtifact() {
        DrawioRuntime runtime = new DrawioRuntime(delegate("{\"type\":\"user\",\"content\":\"请补充信息\"}"));
        List<RuntimeEvent> events = runtime.run(request()).toList().blockingGet();
        List<String> types = events.stream().map(RuntimeEvent::getType).toList();
        assertTrue(types.stream().noneMatch(KernelStatus.EVENT_ARTIFACT_CREATED::equals));
        assertEquals(KernelStatus.EVENT_RUN_COMPLETED, types.get(types.size() - 1));
    }

    @Test
    void reviewerCorrectionOverridesDrawerDraft() {
        // drawer 出了 3 个节点（含悬空边），reviewer 修正成 2 个节点的完整语义图。
        // 若把两段文本拼在一起会因悬空边校验失败；按 agent 分段后应只取 reviewer 的结果。
        List<RuntimeEvent> events = new ArrayList<>();
        events.add(textEvent("agent_drawer",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"开始\"}\n"
                        + "{\"type\":\"node\",\"id\":\"3\",\"label\":\"处理\"}\n"
                        + "{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"2\",\"to\":\"99\"}\n"));
        events.add(textEvent("agent_reviewer",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"开始\"}\n"
                        + "{\"type\":\"node\",\"id\":\"3\",\"label\":\"处理\"}\n"
                        + "{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"2\",\"to\":\"3\"}\n"
                        + "{\"type\":\"done\"}\n"));
        events.add(RuntimeEvent.builder()
                .type(KernelStatus.EVENT_RUN_COMPLETED)
                .payload(Map.of("status", "ok"))
                .build());

        AgentRuntime delegate = new AgentRuntime() {
            @Override
            public String name() {
                return "stub";
            }

            @Override
            public Flowable<RuntimeEvent> run(RuntimeRequest request) {
                return Flowable.fromIterable(events);
            }
        };

        List<RuntimeEvent> produced = new DrawioRuntime(delegate).run(request()).toList().blockingGet();
        RuntimeEvent artifact = produced.stream()
                .filter(e -> KernelStatus.EVENT_ARTIFACT_CREATED.equals(e.getType()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("应使用 reviewer 的修正结果生成产物"));
        assertEquals(2, artifact.getPayload().get("nodeCount"));
        assertEquals(1, artifact.getPayload().get("edgeCount"));
    }

    @Test
    void fallsBackToDrawerWhenReviewerEmitsNoDiagram() {
        // reviewer 只回了一句说明、没有语义图：不能因此丢失 drawer 的初稿
        List<RuntimeEvent> events = new ArrayList<>();
        events.add(textEvent("agent_drawer",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"开始\"}\n"
                        + "{\"type\":\"node\",\"id\":\"3\",\"label\":\"处理\"}\n"
                        + "{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"2\",\"to\":\"3\"}\n"));
        events.add(textEvent("agent_reviewer", "图表检查通过。\n"));
        events.add(RuntimeEvent.builder()
                .type(KernelStatus.EVENT_RUN_COMPLETED)
                .payload(Map.of("status", "ok"))
                .build());

        AgentRuntime delegate = new AgentRuntime() {
            @Override
            public String name() {
                return "stub";
            }

            @Override
            public Flowable<RuntimeEvent> run(RuntimeRequest request) {
                return Flowable.fromIterable(events);
            }
        };

        List<RuntimeEvent> produced = new DrawioRuntime(delegate).run(request()).toList().blockingGet();
        assertTrue(produced.stream().anyMatch(e -> KernelStatus.EVENT_ARTIFACT_CREATED.equals(e.getType())),
                "reviewer 无图时应退回 drawer 结果");
    }

    @Test
    void fallsBackToDrawerWhenReviewerEmitsInvalidDiagram() {
        // 真实场景：reviewer 沿用保留 id（1），校验不通过。
        // 不能因此让整轮失败，应退回 drawer 的合法初稿。
        List<RuntimeEvent> events = new ArrayList<>();
        events.add(textEvent("agent_drawer",
                "{\"type\":\"node\",\"id\":\"2\",\"label\":\"开始\"}\n"
                        + "{\"type\":\"node\",\"id\":\"3\",\"label\":\"处理\"}\n"
                        + "{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"2\",\"to\":\"3\"}\n"));
        events.add(textEvent("agent_reviewer",
                "{\"type\":\"node\",\"id\":\"1\",\"label\":\"开始\"}\n"
                        + "{\"type\":\"node\",\"id\":\"2\",\"label\":\"处理\"}\n"
                        + "{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"1\",\"to\":\"2\"}\n"));
        events.add(RuntimeEvent.builder()
                .type(KernelStatus.EVENT_RUN_COMPLETED)
                .payload(Map.of("status", "ok"))
                .build());

        AgentRuntime delegate = new AgentRuntime() {
            @Override
            public String name() {
                return "stub";
            }

            @Override
            public Flowable<RuntimeEvent> run(RuntimeRequest request) {
                return Flowable.fromIterable(events);
            }
        };

        List<RuntimeEvent> produced = new DrawioRuntime(delegate).run(request()).toList().blockingGet();
        RuntimeEvent artifact = produced.stream()
                .filter(e -> KernelStatus.EVENT_ARTIFACT_CREATED.equals(e.getType()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("reviewer 图非法时应退回 drawer 结果"));
        assertEquals(2, artifact.getPayload().get("nodeCount"));
        assertEquals(1, artifact.getPayload().get("edgeCount"));
        assertTrue(produced.stream().anyMatch(e -> KernelStatus.EVENT_RUN_COMPLETED.equals(e.getType())));
    }

    @Test
    void throwsWhenEveryCandidateIsInvalid() {
        // 所有候选都非法时不能静默成功，要把校验错误抛出去，让 run 进入 FAILED
        String invalid = "{\"type\":\"node\",\"id\":\"1\",\"label\":\"开始\"}\n";
        List<Throwable> errors = new ArrayList<>();
        new DrawioRuntime(delegate(invalid)).run(request())
                .subscribe(event -> { }, errors::add);
        assertEquals(1, errors.size());
        assertTrue(errors.get(0) instanceof cn.szenith.ai.domain.packs.drawio.validator.DiagramValidationException);
        assertEquals("RESERVED_NODE_ID",
                ((cn.szenith.ai.domain.packs.drawio.validator.DiagramValidationException) errors.get(0)).getCode());
    }

    private static RuntimeEvent textEvent(String author, String text) {
        return RuntimeEvent.builder()
                .type(KernelStatus.EVENT_TEXT_DELTA)
                .payload(Map.of("content", text, "author", author))
                .build();
    }

    private static AgentRuntime delegate(String text) {
        return new AgentRuntime() {
            @Override
            public String name() {
                return "stub";
            }

            @Override
            public Flowable<RuntimeEvent> run(RuntimeRequest request) {
                List<RuntimeEvent> events = new ArrayList<>();
                for (String line : text.split("\n")) {
                    events.add(RuntimeEvent.builder()
                            .type(KernelStatus.EVENT_TEXT_DELTA)
                            .payload(Map.of("content", line + "\n"))
                            .build());
                }
                events.add(RuntimeEvent.builder()
                        .type(KernelStatus.EVENT_RUN_COMPLETED)
                        .payload(Map.of("status", "ok"))
                        .build());
                return Flowable.fromIterable(events);
            }
        };
    }

    private static RuntimeRequest request() {
        return RuntimeRequest.builder()
                .workspaceId("ws_alice")
                .userId("alice")
                .conversationId("conv-1")
                .turnId("turn-1")
                .runId("run-1")
                .agentId("300000")
                .input("画一个流程图")
                .build();
    }
}
