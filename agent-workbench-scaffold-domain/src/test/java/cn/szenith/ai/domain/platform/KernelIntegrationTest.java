package cn.szenith.ai.domain.platform;

import cn.szenith.ai.domain.platform.artifact.BlobStore;
import cn.szenith.ai.domain.platform.model.AgentEvent;
import cn.szenith.ai.domain.platform.model.Artifact;
import cn.szenith.ai.domain.platform.model.Conversation;
import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.model.Run;
import cn.szenith.ai.domain.platform.model.Turn;
import cn.szenith.ai.domain.platform.model.Workspace;
import cn.szenith.ai.domain.platform.repository.ArtifactRepository;
import cn.szenith.ai.domain.platform.repository.ConversationRepository;
import cn.szenith.ai.domain.platform.repository.EventStore;
import cn.szenith.ai.domain.platform.repository.RunRepository;
import cn.szenith.ai.domain.platform.repository.TurnRepository;
import cn.szenith.ai.domain.platform.repository.WorkspaceRepository;
import cn.szenith.ai.domain.platform.runtime.AgentRuntime;
import cn.szenith.ai.domain.platform.runtime.fake.FakeAgentRuntime;
import cn.szenith.ai.domain.platform.service.ArtifactService;
import cn.szenith.ai.domain.platform.service.ConversationService;
import cn.szenith.ai.domain.platform.service.RunService;
import cn.szenith.ai.domain.platform.service.WorkspaceService;
import cn.szenith.ai.domain.platform.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2 内核最小闭环：会话 → 轮次 → 运行 → 事件 → 产物 → 续传 → 取消 → 租户隔离。
 *
 * <p>使用内存仓储与 FakeRuntime，不依赖数据库和真实模型。</p>
 */
class KernelIntegrationTest {

    private static final String WS_A = "ws_alice";
    private static final String WS_B = "ws_bob";

    private InMemoryStore store;
    private WorkspaceService workspaceService;
    private ConversationService conversationService;
    private RunService runService;
    private ArtifactService artifactService;

    @BeforeEach
    void setUp() {
        store = new InMemoryStore();
        workspaceService = new WorkspaceService(store.workspaces);
        conversationService = new ConversationService(store.conversations, store.turns, store.runs);
        artifactService = new ArtifactService(store.artifacts, store.blobs);
        runService = new RunService(store.runs, store.turns, store.conversations, store.events, artifactService,
                List.of(new FakeAgentRuntime()));
        TenantContext.set(WS_A);
        workspaceService.ensure(WS_A, "alice");
        workspaceService.ensure(WS_B, "bob");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void fakeRuntimeCompletesTurnAndProducesArtifact() {
        Conversation conversation = conversationService.create(WS_A, "drawio", "演示");
        assertNotNull(conversation.getId());

        ConversationService.TurnCreated created = conversationService.appendTurn(WS_A, conversation.getId(), "画一个登录流程");
        assertNotNull(created);
        assertEquals(1, created.getTurn().getSeq());
        assertEquals(KernelStatus.RUNNING, created.getRun().getStatus());

        Run finished = runService.start(WS_A, created.getRun().getId());
        assertEquals(KernelStatus.SUCCEEDED, finished.getStatus());
        assertEquals(KernelStatus.SUCCEEDED, store.turns.findById(WS_A, created.getTurn().getId()).getStatus());

        List<AgentEvent> events = runService.events(WS_A, created.getRun().getId(), 1, 200);
        assertEquals(List.of(
                KernelStatus.EVENT_RUN_STARTED,
                KernelStatus.EVENT_TEXT_DELTA,
                KernelStatus.EVENT_TEXT_DELTA,
                KernelStatus.EVENT_ARTIFACT_CREATED,
                KernelStatus.EVENT_RUN_COMPLETED), events.stream().map(AgentEvent::getType).toList());
        for (int i = 0; i < events.size(); i++) {
            assertEquals(i + 1, events.get(i).getSeq());
        }

        List<Artifact> artifacts = artifactService.list(WS_A, conversation.getId(), 20);
        assertEquals(1, artifacts.size());
        Artifact artifact = artifacts.get(0);
        assertEquals(1, artifact.getVersion());
        assertEquals("drawio_xml", artifact.getType());
        assertNotNull(artifact.getContentHash());
        assertTrue(artifactService.readContent(WS_A, artifact.getId()).contains("mxfile"));

        // 产物内容已从事件 payload 中剥离，只保留元数据
        String artifactEventPayload = events.get(3).getPayloadJson();
        assertFalse(artifactEventPayload.contains("<mxfile"));
        assertTrue(artifactEventPayload.contains(artifact.getId()));
    }

    @Test
    void eventReplayFromSeqIsStableAndResumable() {
        Conversation conversation = conversationService.create(WS_A, "drawio", "续传");
        ConversationService.TurnCreated created = conversationService.appendTurn(WS_A, conversation.getId(), "hello");
        runService.start(WS_A, created.getRun().getId());

        List<AgentEvent> all = runService.events(WS_A, created.getRun().getId(), 1, 200);
        List<AgentEvent> replay = runService.events(WS_A, created.getRun().getId(), 0, 200);
        assertEquals(all, replay);

        List<AgentEvent> resumed = runService.events(WS_A, created.getRun().getId(), 4, 200);
        assertEquals(all.subList(3, all.size()), resumed);
        assertEquals(4, resumed.get(0).getSeq());
    }

    @Test
    void artifactVersionAndCasDedup() {
        Conversation conversation = conversationService.create(WS_A, "drawio", "版本");
        ConversationService.TurnCreated first = conversationService.appendTurn(WS_A, conversation.getId(), "v1");
        runService.start(WS_A, first.getRun().getId());

        ConversationService.TurnCreated second = conversationService.appendTurn(WS_A, conversation.getId(), "v2");
        assertEquals(2, second.getTurn().getSeq());
        runService.start(WS_A, second.getRun().getId());

        List<Artifact> artifacts = artifactService.list(WS_A, conversation.getId(), 20);
        assertEquals(2, artifacts.size());

        Artifact v1 = artifacts.stream().filter(a -> a.getVersion() == 1).findFirst().orElseThrow();
        Artifact v2 = artifacts.stream().filter(a -> a.getVersion() == 2).findFirst().orElseThrow();
        assertEquals(v1.getContentHash(), v2.getContentHash());
        assertEquals(v1.getBlobKey(), v2.getBlobKey());
        assertEquals(v1.getId(), v2.getParentArtifactId());
        assertEquals(1, store.blobMap.size(), "相同内容只应存一份");
    }

    @Test
    void cancelStopsFurtherEvents() {
        Conversation conversation = conversationService.create(WS_A, "drawio", "取消");
        ConversationService.TurnCreated created = conversationService.appendTurn(WS_A, conversation.getId(), "stop");

        assertTrue(runService.cancel(WS_A, created.getRun().getId()));
        Run run = runService.get(WS_A, created.getRun().getId());
        assertEquals(KernelStatus.CANCELLED, run.getStatus());

        Run afterStart = runService.start(WS_A, created.getRun().getId());
        assertEquals(KernelStatus.CANCELLED, afterStart.getStatus());

        List<AgentEvent> events = runService.events(WS_A, created.getRun().getId(), 1, 200);
        assertEquals(List.of(KernelStatus.EVENT_RUN_CANCELLED), events.stream().map(AgentEvent::getType).toList());
    }

    @Test
    void concurrentStartOnlyExecutesOnce() {
        Conversation conversation = conversationService.create(WS_A, "drawio", "幂等");
        ConversationService.TurnCreated created = conversationService.appendTurn(WS_A, conversation.getId(), "one run");

        Run first = runService.start(WS_A, created.getRun().getId());
        assertEquals(KernelStatus.SUCCEEDED, first.getStatus());
        List<AgentEvent> eventsAfterFirst = runService.events(WS_A, created.getRun().getId(), 1, 200);

        // 重复 start 不应再产生事件或产物
        Run second = runService.start(WS_A, created.getRun().getId());
        assertEquals(KernelStatus.SUCCEEDED, second.getStatus());
        assertEquals(eventsAfterFirst, runService.events(WS_A, created.getRun().getId(), 1, 200));
        assertEquals(1, artifactService.list(WS_A, conversation.getId(), 20).size());
    }

    @Test
    void claimStartIsExclusiveWhileRunning() {
        Conversation conversation = conversationService.create(WS_A, "drawio", "抢占");
        ConversationService.TurnCreated created = conversationService.appendTurn(WS_A, conversation.getId(), "claim");
        String runId = created.getRun().getId();
        long now = System.currentTimeMillis();

        assertEquals(1, store.runs.claimStart(WS_A, runId, now, now - 60_000));
        assertEquals(0, store.runs.claimStart(WS_A, runId, now + 1, now - 60_000), "执行中不能被重复抢占");
        // 启动权过期（进程崩溃残留）后允许重新抢占
        assertEquals(1, store.runs.claimStart(WS_A, runId, now + 1, now + 1));
    }

    @Test
    void budgetExceededFailsRunWithDedicatedErrorCode() {
        RunService budgeted = new RunService(store.runs, store.turns, store.conversations, store.events,
                artifactService, List.of(new ChattyRuntime(50)),
                new cn.szenith.ai.domain.platform.runtime.RunBudget(0, 60_000, 5, 0));

        Conversation conversation = conversationService.create(WS_A, "drawio", "预算");
        ConversationService.TurnCreated created = conversationService.appendTurn(WS_A, conversation.getId(), "spam");

        Run run = budgeted.start(WS_A, created.getRun().getId());
        assertEquals(KernelStatus.FAILED, run.getStatus());
        assertEquals("BUDGET_EXCEEDED", run.getErrorCode());

        List<AgentEvent> events = budgeted.events(WS_A, created.getRun().getId(), 1, 200);
        assertEquals(KernelStatus.EVENT_RUN_STARTED, events.get(0).getType());
        assertEquals(KernelStatus.EVENT_RUN_FAILED, events.get(events.size() - 1).getType());
        assertEquals(4, events.stream().filter(e -> KernelStatus.EVENT_TEXT_DELTA.equals(e.getType())).count(),
                "只应放行预算内的事件（maxEvents=5 含 run.started）");
        // 结构化错误：事件里带稳定 code + 用户可读 message
        AgentEvent failed = events.get(events.size() - 1);
        assertTrue(failed.getPayloadJson().contains("\"errorCode\":\"BUDGET_EXCEEDED\""));
        assertTrue(failed.getPayloadJson().contains("\"message\""));
    }

    @Test
    void invalidDiagramFailsRunWithValidationErrorCode() {
        Conversation conversation = conversationService.create(WS_A, "drawio", "校验失败");
        ConversationService.TurnCreated created = conversationService.appendTurn(
                WS_A, conversation.getId(), "画一个指向不存在节点的图", "drawio");
        RunService service = new RunService(store.runs, store.turns, store.conversations, store.events,
                artifactService, List.of(new cn.szenith.ai.domain.packs.drawio.runtime.DrawioRuntime(
                        new BrokenGraphRuntime())));

        Run run = service.start(WS_A, created.getRun().getId());
        assertEquals(KernelStatus.FAILED, run.getStatus());
        assertEquals("DANGLING_EDGE", run.getErrorCode());

        List<AgentEvent> events = service.events(WS_A, run.getId(), 1, 200);
        AgentEvent failed = events.get(events.size() - 1);
        assertEquals(KernelStatus.EVENT_RUN_FAILED, failed.getType());
        assertTrue(failed.getPayloadJson().contains("\"errorCode\":\"DANGLING_EDGE\""));
        assertTrue(failed.getPayloadJson().contains("\"message\""));
    }

    @Test
    void artifactIsProjectedIntoConversationStateAndInjectedNextTurn() {
        cn.szenith.ai.domain.platform.memory.ConversationStateService stateService =
                new cn.szenith.ai.domain.platform.memory.ConversationStateService(store.conversations);
        CapturingRuntime runtime = new CapturingRuntime();
        RunService service = new RunService(store.runs, store.turns, store.conversations, store.events,
                artifactService, List.of(runtime), cn.szenith.ai.domain.platform.runtime.RunBudget.UNLIMITED,
                stateService, new cn.szenith.ai.domain.platform.context.ContextBuilder(), 8000);

        Conversation conversation = conversationService.create(WS_A, "drawio", "状态");
        ConversationService.TurnCreated first = conversationService.appendTurn(
                WS_A, conversation.getId(), "画一张图", "fake");
        service.start(WS_A, first.getRun().getId());

        cn.szenith.ai.domain.platform.memory.ConversationState state =
                stateService.load(WS_A, conversation.getId());
        assertTrue(state.hasContent(), "产物应投影进 L2 状态");
        assertEquals(1, state.getArtifacts().get("drawio_xml").get("version"));

        // 第二轮：上下文块应带上 L2 状态
        ConversationService.TurnCreated second = conversationService.appendTurn(
                WS_A, conversation.getId(), "再加一个节点", "fake");
        service.start(WS_A, second.getRun().getId());
        assertNotNull(runtime.lastRequest.getContextBlock(), "第二轮应注入 L2 状态");
        assertTrue(runtime.lastRequest.getContextBlock().contains("产物"));
        assertTrue(runtime.lastRequest.getContextTokens() > 0);
    }

    @Test
    void conversationMetricsAggregatesEveryTurn() {
        RunService service = new RunService(store.runs, store.turns, store.conversations, store.events,
                artifactService, List.of(new CapturingRuntime()),
                cn.szenith.ai.domain.platform.runtime.RunBudget.UNLIMITED,
                null, null, 0);

        Conversation conversation = conversationService.create(WS_A, "drawio", "metrics");
        ConversationService.TurnCreated first = conversationService.appendTurn(
                WS_A, conversation.getId(), "画一张图", "fake");
        service.start(WS_A, first.getRun().getId());
        ConversationService.TurnCreated second = conversationService.appendTurn(
                WS_A, conversation.getId(), "再画一张", "fake");
        service.start(WS_A, second.getRun().getId());

        List<cn.szenith.ai.domain.platform.observability.RunMetrics> metrics =
                service.conversationMetrics(WS_A, conversation.getId());
        assertEquals(2, metrics.size());
        // 按 startedAt 倒序：第二轮在前
        assertEquals(second.getRun().getId(), metrics.get(0).getRunId());
        assertEquals(second.getTurn().getId(), metrics.get(0).getTurnId());
        assertEquals(KernelStatus.SUCCEEDED, metrics.get(0).getStatus());
        assertEquals(1, metrics.get(0).getArtifactCount());
        assertTrue(metrics.stream().allMatch(m -> m.getEventCount() > 0));
    }

    @Test
    void runSpanRecordsCoreIdsAndArtifactFacts() {
        cn.szenith.ai.domain.platform.observability.RecordingRunTracer tracer =
                new cn.szenith.ai.domain.platform.observability.RecordingRunTracer();
        RunService service = new RunService(store.runs, store.turns, store.conversations, store.events,
                artifactService, List.of(new CapturingRuntime()),
                cn.szenith.ai.domain.platform.runtime.RunBudget.UNLIMITED,
                null, null, 0, tracer);

        Conversation conversation = conversationService.create(WS_A, "drawio", "trace");
        ConversationService.TurnCreated created = conversationService.appendTurn(
                WS_A, conversation.getId(), "画一张图", "fake");
        service.start(WS_A, created.getRun().getId());

        assertEquals(1, tracer.spans.size());
        cn.szenith.ai.domain.platform.observability.RecordingRunTracer.RecordedSpan span = tracer.spans.get(0);
        assertEquals("agent.run", span.name);
        assertEquals(WS_A, span.attributes.get("workspaceId"));
        assertEquals(conversation.getId(), span.attributes.get("conversationId"));
        assertEquals(created.getRun().getId(), span.attributes.get("runId"));
        assertEquals("drawio_xml", span.attributes.get("artifact.type"));
        assertTrue(span.events.contains("artifact.created"));
        assertTrue(span.events.contains("run.succeeded"));
        assertTrue(span.closed);
    }

    @Test
    void failedRunSpanRecordsErrorCode() {
        cn.szenith.ai.domain.platform.observability.RecordingRunTracer tracer =
                new cn.szenith.ai.domain.platform.observability.RecordingRunTracer();
        RunService service = new RunService(store.runs, store.turns, store.conversations, store.events,
                artifactService, List.of(new ChattyRuntime(50)),
                new cn.szenith.ai.domain.platform.runtime.RunBudget(0, 60_000, 5, 0),
                null, null, 0, tracer);

        Conversation conversation = conversationService.create(WS_A, "drawio", "trace fail");
        ConversationService.TurnCreated created = conversationService.appendTurn(WS_A, conversation.getId(), "spam");
        service.start(WS_A, created.getRun().getId());

        assertEquals("BUDGET_EXCEEDED", tracer.spans.get(0).attributes.get("errorCode"));
        assertNotNull(tracer.spans.get(0).error);
        assertTrue(tracer.spans.get(0).closed);
    }

    @Test
    void tenantCannotReadOtherWorkspaceData() {
        Conversation conversation = conversationService.create(WS_A, "drawio", "私有");
        ConversationService.TurnCreated created = conversationService.appendTurn(WS_A, conversation.getId(), "secret");
        runService.start(WS_A, created.getRun().getId());
        Artifact artifact = artifactService.list(WS_A, conversation.getId(), 20).get(0);

        TenantContext.set(WS_B);
        assertNull(conversationService.get(WS_B, conversation.getId()));
        assertNull(conversationService.appendTurn(WS_B, conversation.getId(), "hack"));
        assertNull(runService.get(WS_B, created.getRun().getId()));
        assertNull(artifactService.get(WS_B, artifact.getId()));
        assertTrue(conversationService.list(WS_B, 0, 20).isEmpty());
        assertTrue(runService.events(WS_B, created.getRun().getId(), 1, 200).isEmpty());

        // 入参与上下文不一致时直接拒绝
        assertThrows(SecurityException.class,
                () -> conversationService.get(WS_A, conversation.getId()));
    }

    @Test
    void attachmentsSurvivePersistAndReachRuntime() {
        CapturingRuntime runtime = new CapturingRuntime();
        RunService service = new RunService(store.runs, store.turns, store.conversations, store.events,
                artifactService, List.of(runtime),
                cn.szenith.ai.domain.platform.runtime.RunBudget.UNLIMITED,
                null, null, 0);

        Conversation conversation = conversationService.create(WS_A, "drawio", "多模态");
        byte[] png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};
        List<cn.szenith.ai.domain.platform.model.TurnAttachment> attachments = List.of(
                cn.szenith.ai.domain.platform.model.TurnAttachment.builder()
                        .name("flow.png")
                        .mimeType("image/png")
                        .dataBase64(java.util.Base64.getEncoder().encodeToString(png))
                        .build());

        ConversationService.TurnCreated created = conversationService.appendTurn(
                WS_A, conversation.getId(), "参考这张图", "fake", attachments);
        // 持久化往返：读回的 turn 仍带附件
        Turn stored = store.turns.findById(WS_A, created.getTurn().getId());
        assertNotNull(stored.getAttachments());
        assertEquals(1, stored.getAttachments().size());
        assertEquals("image/png", stored.getAttachments().get(0).getMimeType());

        service.start(WS_A, created.getRun().getId());
        // 运行时拿到的是解码后的字节，不是 base64
        assertNotNull(runtime.lastRequest.getAttachments());
        assertEquals(1, runtime.lastRequest.getAttachments().size());
        assertArrayEquals(png, runtime.lastRequest.getAttachments().get(0).getBytes());
        assertEquals("image/png", runtime.lastRequest.getAttachments().get(0).getMimeType());
    }

    @Test
    void deletingConversationCascadesTurnsRunsEventsAndArtifacts() {
        ConversationService cascading = new ConversationService(store.conversations, store.turns, store.runs, store.events);
        Conversation conversation = cascading.create(WS_A, "drawio", "待删除");
        ConversationService.TurnCreated created = cascading.appendTurn(WS_A, conversation.getId(), "画一张图");
        runService.start(WS_A, created.getRun().getId());
        Artifact artifact = artifactService.list(WS_A, conversation.getId(), 20).get(0);
        assertFalse(runService.events(WS_A, created.getRun().getId(), 1, 200).isEmpty());

        assertTrue(cascading.delete(WS_A, conversation.getId()));

        assertNull(cascading.get(WS_A, conversation.getId()));
        assertNull(store.turns.findById(WS_A, created.getTurn().getId()));
        assertNull(runService.get(WS_A, created.getRun().getId()));
        assertTrue(runService.events(WS_A, created.getRun().getId(), 1, 200).isEmpty());
        assertEquals(1, artifactService.deleteByConversation(WS_A, conversation.getId()));
        assertNull(artifactService.get(WS_A, artifact.getId()));
    }

    // ============================== 内存实现 ==============================
    private static final class ChattyRuntime implements AgentRuntime {

        private final int count;

        ChattyRuntime(int count) {
            this.count = count;
        }

        @Override
        public String name() {
            // 与 ConversationService 写入 run.runtime 的值保持一致
            return "fake";
        }

        @Override
        public io.reactivex.rxjava3.core.Flowable<cn.szenith.ai.domain.platform.runtime.RuntimeEvent> run(
                cn.szenith.ai.domain.platform.runtime.RuntimeRequest request) {
            io.reactivex.rxjava3.core.Flowable<cn.szenith.ai.domain.platform.runtime.RuntimeEvent> deltas =
                    io.reactivex.rxjava3.core.Flowable.range(1, count)
                            .map(i -> cn.szenith.ai.domain.platform.runtime.RuntimeEvent.builder()
                                    .type(KernelStatus.EVENT_TEXT_DELTA)
                                    .payload(Map.of("content", "e" + i))
                                    .build());
            cn.szenith.ai.domain.platform.runtime.RuntimeEvent started =
                    cn.szenith.ai.domain.platform.runtime.RuntimeEvent.builder()
                            .type(KernelStatus.EVENT_RUN_STARTED)
                            .payload(Map.of("agentId", "300000"))
                            .build();
            return io.reactivex.rxjava3.core.Flowable.concat(
                    io.reactivex.rxjava3.core.Flowable.just(started), deltas);
        }

        @Override
        public void cancel(String runId) {
            // no-op
        }
    }

    /**
     * 发一条产物事件并记录收到的请求，用于验证 L2 投影与上下文注入。
     */
    private static final class CapturingRuntime implements AgentRuntime {

        volatile cn.szenith.ai.domain.platform.runtime.RuntimeRequest lastRequest;

        @Override
        public String name() {
            return "fake";
        }

        @Override
        public io.reactivex.rxjava3.core.Flowable<cn.szenith.ai.domain.platform.runtime.RuntimeEvent> run(
                cn.szenith.ai.domain.platform.runtime.RuntimeRequest request) {
            lastRequest = request;
            return io.reactivex.rxjava3.core.Flowable.just(
                    cn.szenith.ai.domain.platform.runtime.RuntimeEvent.builder()
                            .type(KernelStatus.EVENT_RUN_STARTED)
                            .payload(Map.of("agentId", "300000"))
                            .build(),
                    cn.szenith.ai.domain.platform.runtime.RuntimeEvent.builder()
                            .type(KernelStatus.EVENT_ARTIFACT_CREATED)
                            .payload(new java.util.LinkedHashMap<>(Map.of(
                                    "type", "drawio_xml",
                                    "summary", "图",
                                    "content", "<mxfile/>",
                                    "nodeCount", 3,
                                    "edgeCount", 2)))
                            .build(),
                    cn.szenith.ai.domain.platform.runtime.RuntimeEvent.builder()
                            .type(KernelStatus.EVENT_RUN_COMPLETED)
                            .payload(Map.of("status", "ok"))
                            .build());
        }

        @Override
        public void cancel(String runId) {
            // no-op
        }
    }

    /**
     * 输出一份带悬空连线的语义图，用于验证校验失败会映射成稳定错误码。
     */
    private static final class BrokenGraphRuntime implements AgentRuntime {

        @Override
        public String name() {
            return "drawio";
        }

        @Override
        public io.reactivex.rxjava3.core.Flowable<cn.szenith.ai.domain.platform.runtime.RuntimeEvent> run(
                cn.szenith.ai.domain.platform.runtime.RuntimeRequest request) {
            return io.reactivex.rxjava3.core.Flowable.just(
                    cn.szenith.ai.domain.platform.runtime.RuntimeEvent.builder()
                            .type(KernelStatus.EVENT_RUN_STARTED)
                            .payload(Map.of("agentId", "300000"))
                            .build(),
                    cn.szenith.ai.domain.platform.runtime.RuntimeEvent.builder()
                            .type(KernelStatus.EVENT_TEXT_DELTA)
                            .payload(Map.of(
                                    "content", "{\"type\":\"node\",\"id\":\"2\",\"label\":\"开始\"}\n"
                                            + "{\"type\":\"edge\",\"id\":\"e1\",\"from\":\"2\",\"to\":\"99\"}\n",
                                    "partial", true))
                            .build());
        }

        @Override
        public void cancel(String runId) {
            // no-op
        }
    }

    private static final class InMemoryStore {
        final Map<String, Workspace> workspaceMap = new ConcurrentHashMap<>();
        final Map<String, Conversation> conversationMap = new ConcurrentHashMap<>();
        final Map<String, Turn> turnMap = new ConcurrentHashMap<>();
        final Map<String, Run> runMap = new ConcurrentHashMap<>();
        final Map<String, Long> startClaims = new ConcurrentHashMap<>();
        final Map<String, List<AgentEvent>> eventMap = new ConcurrentHashMap<>();
        final Map<String, Artifact> artifactMap = new ConcurrentHashMap<>();
        final Map<String, byte[]> blobMap = new ConcurrentHashMap<>();

        final WorkspaceRepository workspaces = new WorkspaceRepository() {
            @Override
            public void insertIfAbsent(Workspace workspace) {
                workspaceMap.putIfAbsent(workspace.getId(), workspace);
            }

            @Override
            public Workspace findById(String workspaceId) {
                return workspaceMap.get(workspaceId);
            }
        };

        final ConversationRepository conversations = new ConversationRepository() {
            @Override
            public void insert(Conversation conversation) {
                conversationMap.put(key(conversation.getWorkspaceId(), conversation.getId()), conversation);
            }

            @Override
            public Conversation findById(String workspaceId, String conversationId) {
                return conversationMap.get(key(workspaceId, conversationId));
            }

            @Override
            public Conversation findByIdForUpdate(String workspaceId, String conversationId) {
                return findById(workspaceId, conversationId);
            }

            @Override
            public List<Conversation> listByWorkspace(String workspaceId, long cursor, int limit) {
                long effective = cursor <= 0 ? Long.MAX_VALUE : cursor;
                return conversationMap.values().stream()
                        .filter(c -> c.getWorkspaceId().equals(workspaceId) && c.getLastTurnAt() < effective)
                        .sorted(Comparator.comparingLong(Conversation::getLastTurnAt).reversed())
                        .limit(limit)
                        .toList();
            }

            @Override
            public void touch(String workspaceId, String conversationId, long lastTurnAt) {
                Conversation c = findById(workspaceId, conversationId);
                if (c != null) {
                    c.setLastTurnAt(lastTurnAt);
                }
            }

            @Override
            public void updateStatus(String workspaceId, String conversationId, String status) {
                Conversation c = findById(workspaceId, conversationId);
                if (c != null) {
                    c.setStatus(status);
                }
            }

            @Override
            public void updateState(String workspaceId, String conversationId, String stateJson) {
                Conversation c = findById(workspaceId, conversationId);
                if (c != null) {
                    c.setStateJson(stateJson);
                }
            }

            @Override
            public void delete(String workspaceId, String conversationId) {
                conversationMap.remove(key(workspaceId, conversationId));
            }
        };

        final TurnRepository turns = new TurnRepository() {
            @Override
            public void insert(Turn turn) {
                turnMap.put(key(turn.getWorkspaceId(), turn.getId()), turn);
            }

            @Override
            public Turn findById(String workspaceId, String turnId) {
                return turnMap.get(key(workspaceId, turnId));
            }

            @Override
            public int nextSeq(String workspaceId, String conversationId) {
                return turnMap.values().stream()
                        .filter(t -> t.getWorkspaceId().equals(workspaceId)
                                && t.getConversationId().equals(conversationId))
                        .mapToInt(Turn::getSeq)
                        .max()
                        .orElse(0) + 1;
            }

            @Override
            public List<Turn> listByConversation(String workspaceId, String conversationId, int cursor, int limit) {
                int effective = cursor <= 0 ? Integer.MAX_VALUE : cursor;
                return turnMap.values().stream()
                        .filter(t -> t.getWorkspaceId().equals(workspaceId)
                                && t.getConversationId().equals(conversationId)
                                && t.getSeq() < effective)
                        .sorted(Comparator.comparingInt(Turn::getSeq).reversed())
                        .limit(limit)
                        .toList();
            }

            @Override
            public void updateStatus(String workspaceId, String turnId, String status, long endedAt) {
                Turn turn = findById(workspaceId, turnId);
                if (turn != null) {
                    turn.setStatus(status);
                    turn.setEndedAt(endedAt);
                }
            }

            @Override
            public void deleteByConversation(String workspaceId, String conversationId) {
                turnMap.values().removeIf(t -> t.getWorkspaceId().equals(workspaceId)
                        && t.getConversationId().equals(conversationId));
            }
        };

        final RunRepository runs = new RunRepository() {
            @Override
            public void insert(Run run) {
                runMap.put(key(run.getWorkspaceId(), run.getId()), run);
            }

            @Override
            public Run findById(String workspaceId, String runId) {
                return runMap.get(key(workspaceId, runId));
            }

            @Override
            public long nextSeq(String workspaceId, String runId) {
                Run run = findById(workspaceId, runId);
                if (run == null) {
                    throw new IllegalStateException("run 不存在");
                }
                run.setLastSeq(run.getLastSeq() + 1);
                return run.getLastSeq();
            }

            @Override
            public void updateStatus(String workspaceId, String runId, String status, String errorCode, long endedAt) {
                Run run = findById(workspaceId, runId);
                if (run != null) {
                    run.setStatus(status);
                    run.setErrorCode(errorCode);
                    run.setEndedAt(endedAt);
                }
            }

            @Override
            public int cancelIfRunning(String workspaceId, String runId, long endedAt) {
                Run run = findById(workspaceId, runId);
                if (run == null || !KernelStatus.RUNNING.equals(run.getStatus())) {
                    return 0;
                }
                run.setStatus(KernelStatus.CANCELLED);
                run.setEndedAt(endedAt);
                return 1;
            }

            @Override
            public int claimStart(String workspaceId, String runId, long now, long staleBefore) {
                Run run = findById(workspaceId, runId);
                if (run == null || !KernelStatus.RUNNING.equals(run.getStatus())) {
                    return 0;
                }
                Long claimedAt = startClaims.get(key(workspaceId, runId));
                if (claimedAt != null && claimedAt >= staleBefore) {
                    return 0;
                }
                startClaims.put(key(workspaceId, runId), now);
                return 1;
            }

            @Override
            public int releaseStart(String workspaceId, String runId) {
                return startClaims.remove(key(workspaceId, runId)) == null ? 0 : 1;
            }

            @Override
            public List<Run> listByConversation(String workspaceId, String conversationId) {
                return runMap.values().stream()
                        .filter(r -> r.getWorkspaceId().equals(workspaceId))
                        .filter(r -> {
                            Turn t = turnMap.get(key(workspaceId, r.getTurnId()));
                            return t != null && t.getConversationId().equals(conversationId);
                        })
                        // 同一毫秒内创建时用 turn seq 兜底，保证顺序稳定
                        .sorted(Comparator.comparingLong(Run::getStartedAt).reversed()
                                .thenComparing(r -> turnMap.get(key(workspaceId, r.getTurnId())).getSeq(),
                                        Comparator.reverseOrder()))
                        .toList();
            }

            @Override
            public List<String> listIdsByConversation(String workspaceId, String conversationId) {
                return runMap.values().stream()
                        .filter(r -> r.getWorkspaceId().equals(workspaceId))
                        .filter(r -> {
                            Turn t = turnMap.get(key(workspaceId, r.getTurnId()));
                            return t != null && t.getConversationId().equals(conversationId);
                        })
                        .map(Run::getId)
                        .toList();
            }

            @Override
            public void deleteByConversation(String workspaceId, String conversationId) {
                List<String> ids = listIdsByConversation(workspaceId, conversationId);
                runMap.values().removeIf(r -> ids.contains(r.getId()));
            }
        };

        final EventStore events = new EventStore() {
            @Override
            public AgentEvent append(String workspaceId, String runId, String type, String payloadJson) {
                long seq = runs.nextSeq(workspaceId, runId);
                AgentEvent event = AgentEvent.builder()
                        .runId(runId)
                        .workspaceId(workspaceId)
                        .seq(seq)
                        .type(type)
                        .payloadJson(payloadJson)
                        .createdAt(System.currentTimeMillis())
                        .build();
                eventMap.computeIfAbsent(runId, k -> new ArrayList<>()).add(event);
                return event;
            }

            @Override
            public List<AgentEvent> readFromSeq(String workspaceId, String runId, long fromSeq, int limit) {
                return eventMap.getOrDefault(runId, List.of()).stream()
                        .filter(e -> e.getWorkspaceId().equals(workspaceId) && e.getSeq() >= fromSeq)
                        .sorted(Comparator.comparingLong(AgentEvent::getSeq))
                        .limit(limit)
                        .toList();
            }

            @Override
            public int deleteByRunIds(String workspaceId, List<String> runIds) {
                if (runIds == null || runIds.isEmpty()) {
                    return 0;
                }
                int removed = 0;
                for (String runId : runIds) {
                    List<AgentEvent> list = eventMap.remove(runId);
                    if (list != null) {
                        removed += list.size();
                    }
                }
                return removed;
            }
        };

        final ArtifactRepository artifacts = new ArtifactRepository() {
            @Override
            public void insert(Artifact artifact) {
                artifactMap.put(key(artifact.getWorkspaceId(), artifact.getId()), artifact);
            }

            @Override
            public Artifact findById(String workspaceId, String artifactId) {
                return artifactMap.get(key(workspaceId, artifactId));
            }

            @Override
            public Artifact findLatest(String workspaceId, String conversationId, String type) {
                return artifactMap.values().stream()
                        .filter(a -> a.getWorkspaceId().equals(workspaceId)
                                && a.getConversationId().equals(conversationId)
                                && a.getType().equals(type))
                        .max(Comparator.comparingInt(Artifact::getVersion))
                        .orElse(null);
            }

            @Override
            public List<Artifact> listByConversation(String workspaceId, String conversationId, int limit) {
                return artifactMap.values().stream()
                        .filter(a -> a.getWorkspaceId().equals(workspaceId)
                                && a.getConversationId().equals(conversationId))
                        .sorted(Comparator.comparingLong(Artifact::getCreatedAt).reversed())
                        .limit(limit)
                        .toList();
            }

            @Override
            public int deleteByConversation(String workspaceId, String conversationId) {
                int before = artifactMap.size();
                artifactMap.values().removeIf(a -> a.getWorkspaceId().equals(workspaceId)
                        && a.getConversationId().equals(conversationId));
                return before - artifactMap.size();
            }
        };

        final BlobStore blobs = new BlobStore() {
            @Override
            public String put(String contentHash, byte[] content) {
                blobMap.putIfAbsent(contentHash, content);
                return "sha256/" + contentHash;
            }

            @Override
            public byte[] get(String blobKey) {
                return blobMap.get(blobKey.substring("sha256/".length()));
            }

            @Override
            public boolean exists(String blobKey) {
                return blobMap.containsKey(blobKey.substring("sha256/".length()));
            }

            int size() {
                return blobMap.size();
            }
        };

        static String key(String workspaceId, String id) {
            return workspaceId + "|" + id;
        }
    }
}
