package cn.szenith.ai.domain.platform.service;

import cn.szenith.ai.domain.platform.memory.ConversationStateService;
import cn.szenith.ai.domain.platform.context.ContextBuilder;
import cn.szenith.ai.domain.platform.context.ContextRequest;
import cn.szenith.ai.domain.platform.context.ContextResult;
import cn.szenith.ai.domain.platform.model.AgentEvent;
import cn.szenith.ai.domain.platform.model.Artifact;
import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.model.Conversation;
import cn.szenith.ai.domain.platform.model.ErrorCode;
import cn.szenith.ai.domain.platform.model.Run;
import cn.szenith.ai.domain.platform.model.Turn;
import cn.szenith.ai.domain.platform.observability.RunTracer;
import cn.szenith.ai.domain.platform.repository.ConversationRepository;
import cn.szenith.ai.domain.platform.repository.EventStore;
import cn.szenith.ai.domain.platform.repository.RunRepository;
import cn.szenith.ai.domain.platform.repository.TurnRepository;
import cn.szenith.ai.domain.platform.runtime.AgentRuntime;
import cn.szenith.ai.domain.platform.runtime.BlockingEventStream;
import cn.szenith.ai.domain.platform.runtime.BudgetedRuntime;
import cn.szenith.ai.domain.platform.runtime.RunBudget;
import cn.szenith.ai.domain.platform.runtime.RuntimeEvent;
import cn.szenith.ai.domain.platform.runtime.RuntimeRequest;
import cn.szenith.ai.domain.platform.tenant.TenantContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 执行 run：调用 AgentRuntime，按顺序落事件，产物写 CAS。
 */
public class RunService {

    private static final ObjectMapper JSON = new ObjectMapper();
    /** 启动权有效期：超过该时间视为进程崩溃残留，允许其它请求重新抢占 */
    private static final long START_CLAIM_TTL_MILLIS = 10 * 60 * 1000L;

    private final RunRepository runRepository;
    private final TurnRepository turnRepository;
    private final ConversationRepository conversationRepository;
    private final EventStore eventStore;
    private final ArtifactService artifactService;
    private final Map<String, AgentRuntime> runtimes;
    /** 默认 run 预算；由触发器层按配置注入，UNLIMITED 表示不限制 */
    private final RunBudget defaultBudget;
    /** L2 会话状态；为 null 时不做状态注入与合并 */
    private final ConversationStateService conversationStateService;
    private final ContextBuilder contextBuilder;
    /** L1 上下文 token 预算；<=0 表示不限制 */
    private final int contextMaxTokens;
    /** run 级观测（ADR-006）；默认空实现，装配层可换成 OTel */
    private final RunTracer tracer;
    /**
     * appendTurn 到 start 之间的自定义模型配置。只在内存中短暂存在，
     * start 消费后立即移除；进程重启会丢失，run 会以默认模型执行。
     */
    private final Map<String, RuntimeRequest> pendingConfigs = new ConcurrentHashMap<>();

    public RunService(RunRepository runRepository,
                      TurnRepository turnRepository,
                      ConversationRepository conversationRepository,
                      EventStore eventStore,
                      ArtifactService artifactService,
                      List<AgentRuntime> runtimeList) {
        this(runRepository, turnRepository, conversationRepository, eventStore,
                artifactService, runtimeList, RunBudget.UNLIMITED);
    }

    public RunService(RunRepository runRepository,
                      TurnRepository turnRepository,
                      ConversationRepository conversationRepository,
                      EventStore eventStore,
                      ArtifactService artifactService,
                      List<AgentRuntime> runtimeList,
                      RunBudget defaultBudget) {
        this(runRepository, turnRepository, conversationRepository, eventStore,
                artifactService, runtimeList, defaultBudget, null, null, 0);
    }

    public RunService(RunRepository runRepository,
                      TurnRepository turnRepository,
                      ConversationRepository conversationRepository,
                      EventStore eventStore,
                      ArtifactService artifactService,
                      List<AgentRuntime> runtimeList,
                      RunBudget defaultBudget,
                      ConversationStateService conversationStateService,
                      ContextBuilder contextBuilder,
                      int contextMaxTokens) {
        this(runRepository, turnRepository, conversationRepository, eventStore, artifactService, runtimeList,
                defaultBudget, conversationStateService, contextBuilder, contextMaxTokens, RunTracer.NOOP);
    }

    public RunService(RunRepository runRepository,
                      TurnRepository turnRepository,
                      ConversationRepository conversationRepository,
                      EventStore eventStore,
                      ArtifactService artifactService,
                      List<AgentRuntime> runtimeList,
                      RunBudget defaultBudget,
                      ConversationStateService conversationStateService,
                      ContextBuilder contextBuilder,
                      int contextMaxTokens,
                      RunTracer tracer) {
        this.runRepository = runRepository;
        this.turnRepository = turnRepository;
        this.conversationRepository = conversationRepository;
        this.eventStore = eventStore;
        this.artifactService = artifactService;
        this.defaultBudget = defaultBudget == null ? RunBudget.UNLIMITED : defaultBudget;
        this.conversationStateService = conversationStateService;
        this.contextBuilder = contextBuilder == null ? new ContextBuilder() : contextBuilder;
        this.contextMaxTokens = contextMaxTokens;
        this.tracer = tracer == null ? RunTracer.NOOP : tracer;
        this.runtimes = new LinkedHashMap<>();
        for (AgentRuntime runtime : runtimeList) {
            // 统一套预算装饰器：预算来自服务端配置，客户端无法覆盖。
            // 在构造期包装一次，cancel 仍能通过装饰器转发到真实运行时。
            runtimes.put(runtime.name(), defaultBudget.limited() ? new BudgetedRuntime(runtime) : runtime);
        }
    }

    public Run get(String workspaceId, String runId) {
        TenantContext.verify(workspaceId);
        return runRepository.findById(workspaceId, runId);
    }

    public List<AgentEvent> events(String workspaceId, String runId, long fromSeq, int limit) {
        TenantContext.verify(workspaceId);
        return eventStore.readFromSeq(workspaceId, runId, fromSeq, limit);
    }

    /**
     * 会话下所有 run 的成本/延迟指标（P4-10），按开始时间倒序。
     * 前端用 turnId 关联到历史产物，展示每轮 token 与耗时。
     */
    public List<cn.szenith.ai.domain.platform.observability.RunMetrics> conversationMetrics(
            String workspaceId, String conversationId) {
        TenantContext.verify(workspaceId);
        return runRepository.listByConversation(workspaceId, conversationId).stream()
                .map(run -> cn.szenith.ai.domain.platform.observability.RunMetrics.of(
                        run, eventStore.readFromSeq(workspaceId, run.getId(), 1, 5000)))
                .toList();
    }

    /**
     * 单 run 的成本/延迟指标，从事件日志投影得到（P4-10）。
     */
    public cn.szenith.ai.domain.platform.observability.RunMetrics metrics(String workspaceId, String runId) {
        TenantContext.verify(workspaceId);
        Run run = runRepository.findById(workspaceId, runId);
        if (run == null) {
            return null;
        }
        List<AgentEvent> events = eventStore.readFromSeq(workspaceId, runId, 1, 5000);
        return cn.szenith.ai.domain.platform.observability.RunMetrics.of(run, events);
    }

    /**
     * 记录 appendTurn 时的自定义模型配置，等待 start 消费。
     */
    public void registerCustomConfig(String runId,
                                     String baseUrl,
                                     String apiKey,
                                     String completionsPath,
                                     String model) {
        if (runId == null) {
            return;
        }
        pendingConfigs.put(runId, RuntimeRequest.builder()
                .customBaseUrl(baseUrl)
                .customApiKey(apiKey)
                .customCompletionsPath(completionsPath)
                .customModel(model)
                .build());
    }

    /**
     * 同步执行直到运行结束。FakeRuntime 用于验证内核；ADK Adapter 在 P3 接入。
     */
    public Run start(String workspaceId, String runId) {
        return start(workspaceId, workspaceId, runId);
    }

    /**
     * @param userId 运行时身份（ADK session 归属），不参与平台权限判断
     */
    public Run start(String workspaceId, String userId, String runId) {
        TenantContext.verify(workspaceId);
        RuntimeRequest custom = pendingConfigs.remove(runId);
        Run run = runRepository.findById(workspaceId, runId);
        if (run == null) {
            return null;
        }
        if (!KernelStatus.RUNNING.equals(run.getStatus())) {
            return run;
        }
        // 启动幂等：只有抢到启动权的请求真正执行；重复 / 并发调用直接返回当前状态，
        // 避免同一 turn 产生两份事件与产物。启动权超过 10 分钟视为进程崩溃残留，允许重试。
        long now = System.currentTimeMillis();
        if (runRepository.claimStart(workspaceId, runId, now, now - START_CLAIM_TTL_MILLIS) == 0) {
            return runRepository.findById(workspaceId, runId);
        }
        Turn turn = turnRepository.findById(workspaceId, run.getTurnId());
        if (turn == null) {
            runRepository.releaseStart(workspaceId, runId);
            fail(workspaceId, run, ErrorCode.TURN_NOT_FOUND);
            return runRepository.findById(workspaceId, runId);
        }

        AgentRuntime runtime = runtimes.get(run.getRuntime());
        if (runtime == null) {
            runRepository.releaseStart(workspaceId, runId);
            fail(workspaceId, run, ErrorCode.RUNTIME_NOT_FOUND);
            return runRepository.findById(workspaceId, runId);
        }

        RuntimeRequest request = RuntimeRequest.builder()
                .workspaceId(workspaceId)
                .userId(userId)
                .conversationId(turn.getConversationId())
                .turnId(turn.getId())
                .runId(run.getId())
                .agentId(resolveAgentId(workspaceId, turn.getConversationId()))
                .input(turn.getUserInput())
                .attachments(toRuntimeAttachments(turn))
                .budget(defaultBudget)
                .build();
        if (custom != null) {
            request.setCustomBaseUrl(custom.getCustomBaseUrl());
            request.setCustomApiKey(custom.getCustomApiKey());
            request.setCustomCompletionsPath(custom.getCustomCompletionsPath());
            request.setCustomModel(custom.getCustomModel());
        }
        attachContext(workspaceId, turn, request);

        RunTracer.Span span = tracer.start("agent.run", Map.of(
                "workspaceId", workspaceId,
                "conversationId", turn.getConversationId(),
                "turnId", turn.getId(),
                "runId", run.getId(),
                "agentId", request.getAgentId() == null ? "" : request.getAgentId(),
                "runtime", run.getRuntime() == null ? "" : run.getRuntime()));
        try {
            BlockingEventStream stream = BlockingEventStream.subscribe(runtime.run(request));
            try {
                for (RuntimeEvent event : stream) {
                    Run latest = runRepository.findById(workspaceId, runId);
                    if (latest == null || KernelStatus.CANCELLED.equals(latest.getStatus())) {
                        span.event("run.cancelled");
                        return latest;
                    }
                    traceEvent(span, event);
                    handleEvent(workspaceId, run, turn, event);
                }
            } finally {
                stream.close();
            }

            Run latest = runRepository.findById(workspaceId, runId);
            if (latest != null && KernelStatus.CANCELLED.equals(latest.getStatus())) {
                return latest;
            }
            long endedAt = System.currentTimeMillis();
            runRepository.updateStatus(workspaceId, runId, KernelStatus.SUCCEEDED, null, endedAt);
            turnRepository.updateStatus(workspaceId, turn.getId(), KernelStatus.SUCCEEDED, endedAt);
            span.event("run.succeeded");
        } catch (Exception e) {
            ErrorCode errorCode = ErrorCode.from(e);
            span.error(e);
            span.attribute("errorCode", errorCode.code());
            fail(workspaceId, run, errorCode);
        } finally {
            span.close();
        }
        return runRepository.findById(workspaceId, runId);
    }

    public boolean cancel(String workspaceId, String runId) {
        TenantContext.verify(workspaceId);
        pendingConfigs.remove(runId);
        Run current = runRepository.findById(workspaceId, runId);
        if (current != null && KernelStatus.RUNNING.equals(current.getStatus())) {
            AgentRuntime runtime = runtimes.get(current.getRuntime());
            if (runtime != null) {
                runtime.cancel(runId);
            }
        }
        long now = System.currentTimeMillis();
        int updated = runRepository.cancelIfRunning(workspaceId, runId, now);
        if (updated > 0) {
            eventStore.append(workspaceId, runId, KernelStatus.EVENT_RUN_CANCELLED,
                    toJson(Map.of("status", KernelStatus.CANCELLED)));
            Run run = runRepository.findById(workspaceId, runId);
            if (run != null) {
                turnRepository.updateStatus(workspaceId, run.getTurnId(), KernelStatus.CANCELLED, now);
            }
            return true;
        }
        Run run = runRepository.findById(workspaceId, runId);
        return run != null && KernelStatus.CANCELLED.equals(run.getStatus());
    }

    /**
     * 组装 L1 工作上下文：L2 状态 + 历史轮次，按 token 预算裁剪。
     *
     * <p>只把「会话状态块」交给运行时；历史轮次是否注入由场景决定（ADK 自己维护
     * session 历史，重复注入反而会让模型看到两遍）。</p>
     */
    private void attachContext(String workspaceId, Turn turn, RuntimeRequest request) {
        if (conversationStateService == null) {
            return;
        }
        cn.szenith.ai.domain.platform.memory.ConversationState state =
                conversationStateService.load(workspaceId, turn.getConversationId());
        if (!state.hasContent()) {
            return;
        }
        ContextResult result = contextBuilder.build(ContextRequest.builder()
                .userInput(turn.getUserInput())
                .conversationState(state)
                .historyNewestFirst(List.of())
                .maxTokens(contextMaxTokens)
                .build());
        if (!result.getConversationStateBlock().isBlank()) {
            request.setContextBlock(result.getConversationStateBlock());
            request.setContextTokens(result.getEstimatedTokens());
        }
    }

    /**
     * 把关键事件映射成 trace 里的属性/事件，保证单 run 能在 trace 中还原调用链。
     */
    private static void traceEvent(RunTracer.Span span, RuntimeEvent event) {
        if (KernelStatus.EVENT_ARTIFACT_CREATED.equals(event.getType())) {
            Map<String, Object> payload = event.getPayload();
            if (payload != null) {
                span.event("artifact.created");
                span.attribute("artifact.type", stringValue(payload.get("type"), ""));
                span.attribute("artifact.nodeCount", stringValue(payload.get("nodeCount"), "0"));
                span.attribute("artifact.edgeCount", stringValue(payload.get("edgeCount"), "0"));
            }
        } else if (KernelStatus.EVENT_USAGE.equals(event.getType())) {
            Map<String, Object> payload = event.getPayload();
            if (payload != null && payload.get("totalTokens") != null) {
                span.attribute("gen_ai.usage.total_tokens", String.valueOf(payload.get("totalTokens")));
            }
        } else if (KernelStatus.EVENT_TOOL_CALL.equals(event.getType())) {
            Map<String, Object> payload = event.getPayload();
            if (payload != null && payload.get("name") != null) {
                span.event("tool.call");
                span.attribute("tool.name", String.valueOf(payload.get("name")));
            }
        }
    }

    private void handleEvent(String workspaceId, Run run, Turn turn, RuntimeEvent event) {
        Map<String, Object> payload = event.getPayload() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(event.getPayload());

        if (KernelStatus.EVENT_ARTIFACT_CREATED.equals(event.getType())) {
            String type = stringValue(payload.get("type"), "artifact");
            String content = stringValue(payload.get("content"), "");
            String title = stringValue(payload.get("title"), null);
            Artifact artifact = artifactService.save(
                    workspaceId, turn.getConversationId(), turn.getId(), type, title, content);
            payload.remove("content");
            payload.put("artifactId", artifact.getId());
            payload.put("contentHash", artifact.getContentHash());
            payload.put("version", artifact.getVersion());
            payload.put("size", artifact.getSize());
            // 前端用 turnId 把历史产物精确关联回对话轮次（标题/卡片）
            payload.put("turnId", turn.getId());
        }

        AgentEvent appended = eventStore.append(workspaceId, run.getId(), event.getType(), toJson(payload));

        if (conversationStateService == null) {
            return;
        }
        // 产物本身就是「当前这张图」的事实来源：直接投影进 L2，
        // 场景运行时不需要重复上报版本号（版本由平台分配）。
        if (KernelStatus.EVENT_ARTIFACT_CREATED.equals(event.getType())) {
            Map<String, Object> fact = new LinkedHashMap<>();
            fact.put("version", payload.get("version"));
            fact.put("size", payload.get("size"));
            if (payload.get("nodeCount") != null) {
                fact.put("nodeCount", payload.get("nodeCount"));
            }
            if (payload.get("edgeCount") != null) {
                fact.put("edgeCount", payload.get("edgeCount"));
            }
            if (payload.get("summary") != null) {
                fact.put("summary", payload.get("summary"));
            }
            if (payload.get("title") != null) {
                fact.put("title", payload.get("title"));
            }
            conversationStateService.applyDelta(workspaceId, turn.getConversationId(), appended.getSeq(),
                    Map.of("artifacts", Map.of(stringValue(payload.get("type"), "artifact"), fact)));
        } else if (KernelStatus.EVENT_STATE_DELTA.equals(event.getType())) {
            conversationStateService.applyDelta(workspaceId, turn.getConversationId(), appended.getSeq(), payload);
        }
    }

    private String resolveAgentId(String workspaceId, String conversationId) {        if (conversationId == null) {
            return null;
        }
        Conversation conversation = conversationRepository.findById(workspaceId, conversationId);
        return conversation == null ? null : conversation.getAgentId();
    }

    /**
     * 把持久化的附件（base64）转成运行时附件（字节）。
     * 解析失败的单个附件直接跳过，不影响整轮文本输入。
     */
    private java.util.List<RuntimeRequest.Attachment> toRuntimeAttachments(Turn turn) {
        if (turn == null || turn.getAttachments() == null || turn.getAttachments().isEmpty()) {
            return null;
        }
        java.util.List<RuntimeRequest.Attachment> result = new java.util.ArrayList<>();
        for (cn.szenith.ai.domain.platform.model.TurnAttachment attachment : turn.getAttachments()) {
            if (attachment == null || attachment.getDataBase64() == null || attachment.getDataBase64().isBlank()) {
                continue;
            }
            try {
                byte[] bytes = java.util.Base64.getDecoder().decode(attachment.getDataBase64());
                result.add(RuntimeRequest.Attachment.builder()
                        .name(attachment.getName())
                        .mimeType(attachment.getMimeType())
                        .bytes(bytes)
                        .build());
            } catch (IllegalArgumentException ignored) {
                // 单个附件损坏：跳过，不影响文本输入
            }
        }
        return result.isEmpty() ? null : result;
    }

    private void fail(String workspaceId, Run run, ErrorCode errorCode) {        long now = System.currentTimeMillis();
        String code = errorCode == null ? ErrorCode.RUNTIME_ERROR.code() : errorCode.code();
        try {
            // 事件里同时带稳定 code 与面向用户的 message，前端按 code 展示/埋点
            eventStore.append(workspaceId, run.getId(), KernelStatus.EVENT_RUN_FAILED,
                    toJson(Map.of(
                            "errorCode", code,
                            "message", errorCode == null ? ErrorCode.RUNTIME_ERROR.userMessage()
                                    : errorCode.userMessage())));
        } catch (Exception ignored) {
            // 事件写入失败不能掩盖原始失败
        }
        runRepository.updateStatus(workspaceId, run.getId(), KernelStatus.FAILED, code, now);
        turnRepository.updateStatus(workspaceId, run.getTurnId(), KernelStatus.FAILED, now);
    }

    private static String stringValue(Object value, String defaultValue) {
        return value == null ? defaultValue : String.valueOf(value);
    }

    static String toJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("事件序列化失败", e);
        }
    }
}
