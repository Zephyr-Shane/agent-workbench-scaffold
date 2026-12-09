package cn.szenith.ai.trigger.http;

import cn.szenith.ai.api.dto.KernelAppendTurnRequest;
import cn.szenith.ai.api.dto.KernelCreateConversationRequest;
import cn.szenith.ai.api.response.Response;
import cn.szenith.ai.domain.platform.model.AgentEvent;
import cn.szenith.ai.domain.platform.model.Artifact;
import cn.szenith.ai.domain.platform.model.Conversation;
import cn.szenith.ai.domain.platform.model.Run;
import cn.szenith.ai.domain.platform.model.Turn;
import cn.szenith.ai.domain.platform.service.ArtifactService;
import cn.szenith.ai.domain.platform.service.ConversationService;
import cn.szenith.ai.domain.platform.service.RunService;
import cn.szenith.ai.domain.platform.service.WorkspaceService;
import cn.szenith.ai.trigger.security.AuthContext;
import cn.szenith.ai.trigger.security.AuthUser;
import cn.szenith.ai.types.enums.ResponseCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.annotation.Resource;
import java.util.List;

/**
 * 平台内核最小闭环接口。
 *
 * <p>身份只从 token 推导；{@code workspaceId} 由 {@link AuthUser#workspaceId()} 提供，
 * 所有查询/写入都带上该租户边界。</p>
 */
@RestController
@RequestMapping("/api/v1/kernel")
public class KernelController {

    @Resource
    private WorkspaceService workspaceService;
    @Resource
    private ConversationService conversationService;
    @Resource
    private RunService runService;
    @Resource
    private ArtifactService artifactService;
    @Resource
    private RunEventStreamer runEventStreamer;

    /** DrawIO 智能体 id；命中时使用语义图运行时 */
    @Value("${platform.drawio.agent-id:300000}")
    private String drawioAgentId;
    /** fake / adk：本地无模型时保持 fake，接入真实模型时切 adk */
    @Value("${platform.drawio.runtime:adk}")
    private String drawioRuntime;

    // ============================== 会话 ==============================

    @PostMapping("conversations")
    public Response<Conversation> createConversation(@RequestBody KernelCreateConversationRequest request) {
        String workspaceId = currentWorkspace();
        Conversation conversation = conversationService.create(
                workspaceId,
                request == null ? null : request.getAgentId(),
                request == null ? null : request.getTitle());
        return ok(conversation);
    }

    @GetMapping("conversations")
    public Response<List<Conversation>> listConversations(@RequestParam(name = "cursor", defaultValue = "0") long cursor,
                                                          @RequestParam(name = "limit", defaultValue = "20") int limit) {
        return ok(conversationService.list(currentWorkspace(), cursor, clamp(limit)));
    }

    @GetMapping("conversations/{conversationId}")
    public Response<Conversation> getConversation(@PathVariable("conversationId") String conversationId) {
        Conversation conversation = conversationService.get(currentWorkspace(), conversationId);
        if (conversation == null) {
            return fail("会话不存在");
        }
        return ok(conversation);
    }

    @Transactional
    @PostMapping("conversations/{conversationId}/turns")
    public Response<ConversationService.TurnCreated> appendTurn(@PathVariable("conversationId") String conversationId,
                                                                @RequestBody KernelAppendTurnRequest request) {
        if (request == null || request.getInput() == null || request.getInput().isBlank()) {
            return fail("输入不能为空");
        }
        String attachmentError = validateAttachments(request.getAttachments());
        if (attachmentError != null) {
            return fail(attachmentError);
        }
        String workspaceId = currentWorkspace();
        Conversation conversation = conversationService.get(workspaceId, conversationId);
        if (conversation == null) {
            return fail("会话不存在");
        }
        java.util.List<cn.szenith.ai.domain.platform.model.TurnAttachment> attachments =
                toTurnAttachments(request.getAttachments());
        ConversationService.TurnCreated created = conversationService.appendTurn(
                workspaceId, conversationId, request.getInput(), runtimeFor(conversation.getAgentId()), attachments);
        if (created == null) {
            return fail("会话不存在");
        }
        runService.registerCustomConfig(created.getRun().getId(),
                request.getCustomBaseUrl(),
                request.getCustomApiKey(),
                request.getCustomCompletionsPath(),
                request.getCustomModel());
        return ok(created);
    }

    @GetMapping("conversations/{conversationId}/turns")
    public Response<List<Turn>> listTurns(@PathVariable("conversationId") String conversationId,
                                          @RequestParam(name = "cursor", defaultValue = "0") int cursor,
                                          @RequestParam(name = "limit", defaultValue = "20") int limit) {
        if (conversationService.get(currentWorkspace(), conversationId) == null) {
            return fail("会话不存在");
        }
        return ok(conversationService.listTurns(currentWorkspace(), conversationId, cursor, clamp(limit)));
    }

    @GetMapping("conversations/{conversationId}/artifacts")
    public Response<List<Artifact>> listArtifacts(@PathVariable("conversationId") String conversationId,
                                                  @RequestParam(name = "limit", defaultValue = "20") int limit) {
        if (conversationService.get(currentWorkspace(), conversationId) == null) {
            return fail("会话不存在");
        }
        return ok(artifactService.list(currentWorkspace(), conversationId, clamp(limit)));
    }

    /**
     * 会话下每轮 run 的成本 / 延迟指标（P4-10），前端按 turnId 关联历史版本。
     */
    @GetMapping("conversations/{conversationId}/metrics")
    public Response<List<cn.szenith.ai.domain.platform.observability.RunMetrics>> conversationMetrics(
            @PathVariable("conversationId") String conversationId) {
        if (conversationService.get(currentWorkspace(), conversationId) == null) {
            return fail("会话不存在");
        }
        return ok(runService.conversationMetrics(currentWorkspace(), conversationId));
    }

    // ============================== 运行 ==============================

    @PostMapping("runs/{runId}/start")
    public Response<Run> startRun(@PathVariable("runId") String runId) {
        Run run = runService.start(currentWorkspace(), AuthContext.userId(), runId);
        if (run == null) {
            return fail("运行不存在");
        }
        return ok(run);
    }

    @PostMapping("runs/{runId}/cancel")
    public Response<Boolean> cancelRun(@PathVariable("runId") String runId) {
        return ok(runService.cancel(currentWorkspace(), runId));
    }

    @GetMapping("runs/{runId}")
    public Response<Run> getRun(@PathVariable("runId") String runId) {
        Run run = runService.get(currentWorkspace(), runId);
        if (run == null) {
            return fail("运行不存在");
        }
        return ok(run);
    }

    @GetMapping("runs/{runId}/events")
    public Response<List<AgentEvent>> listEvents(@PathVariable("runId") String runId,
                                                 @RequestParam(name = "fromSeq", defaultValue = "1") long fromSeq,
                                                 @RequestParam(name = "limit", defaultValue = "200") int limit) {
        if (runService.get(currentWorkspace(), runId) == null) {
            return fail("运行不存在");
        }
        return ok(runService.events(currentWorkspace(), runId, fromSeq, clamp(limit)));
    }

    /**
     * 单 run 成本 / 延迟指标（P4-10）。数据来自事件日志投影，不额外存储。
     */
    @GetMapping("runs/{runId}/metrics")
    public Response<cn.szenith.ai.domain.platform.observability.RunMetrics> runMetrics(
            @PathVariable("runId") String runId) {
        cn.szenith.ai.domain.platform.observability.RunMetrics metrics =
                runService.metrics(currentWorkspace(), runId);
        if (metrics == null) {
            return fail("运行不存在");
        }
        return ok(metrics);
    }

    /**
     * SSE 事件流。客户端可带 {@code Last-Event-ID} 或 {@code fromSeq} 续传。
     */
    @GetMapping(value = "runs/{runId}/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvents(@PathVariable("runId") String runId,
                                   @RequestParam(name = "fromSeq", defaultValue = "1") long fromSeq,
                                   @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        long effectiveFrom = fromSeq;
        if (lastEventId != null && !lastEventId.isBlank()) {
            try {
                effectiveFrom = Long.parseLong(lastEventId.trim()) + 1;
            } catch (NumberFormatException ignored) {
                // 非法 Last-Event-ID 时退回 fromSeq
            }
        }
        return runEventStreamer.stream(currentWorkspace(), runId, effectiveFrom);
    }

    // ============================== 产物 ==============================

    @GetMapping("artifacts/{artifactId}")
    public Response<Artifact> getArtifact(@PathVariable("artifactId") String artifactId) {
        Artifact artifact = artifactService.get(currentWorkspace(), artifactId);
        if (artifact == null) {
            return fail("产物不存在");
        }
        return ok(artifact);
    }

    @GetMapping(value = "artifacts/{artifactId}/content", produces = "text/plain;charset=UTF-8")
    public String artifactContent(@PathVariable("artifactId") String artifactId) {
        String content = artifactService.readContent(currentWorkspace(), artifactId);
        return content == null ? "" : content;
    }

    // ============================== 辅助 ==============================

    private String currentWorkspace() {
        AuthUser user = AuthContext.require();
        workspaceService.ensure(user.workspaceId(), user.userId());
        return user.workspaceId();
    }

    private String runtimeFor(String agentId) {
        if (agentId != null && agentId.equals(drawioAgentId)) {
            if ("demo".equalsIgnoreCase(drawioRuntime)) {
                return "drawio-demo";
            }
            if ("demo-slow".equalsIgnoreCase(drawioRuntime)) {
                return "drawio-demo-slow";
            }
            if (!"fake".equalsIgnoreCase(drawioRuntime)) {
                return "drawio";
            }
        }
        return "fake";
    }

    private static int clamp(int limit) {
        if (limit <= 0) {
            return 20;
        }
        return Math.min(limit, 200);
    }

    /** 单个附件最大 base64 长度（约 6MB 原图）；超过直接拒绝，避免撑爆 DB 行与内存 */
    private static final int MAX_ATTACHMENT_BASE64_LENGTH = 8 * 1024 * 1024;

    /**
     * 附件基本校验：数量、单条大小。返回错误文案；null 表示通过。
     */
    private static String validateAttachments(java.util.List<KernelAppendTurnRequest.Attachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return null;
        }
        if (attachments.size() > 6) {
            return "单轮附件不能超过 6 个";
        }
        for (KernelAppendTurnRequest.Attachment attachment : attachments) {
            if (attachment == null) {
                continue;
            }
            String data = attachment.getDataBase64();
            if (data != null && data.length() > MAX_ATTACHMENT_BASE64_LENGTH) {
                return "附件「" + (attachment.getName() == null ? "未命名" : attachment.getName()) + "」过大（上限约 6MB）";
            }
        }
        return null;
    }

    /**
     * 请求体附件 → 持久化附件。只做格式转换，不做大小限制（限制在服务端配置侧处理）。
     * 空/非法 base64 的条目直接跳过，避免一条坏附件让整轮请求失败。
     */
    private static java.util.List<cn.szenith.ai.domain.platform.model.TurnAttachment> toTurnAttachments(
            java.util.List<KernelAppendTurnRequest.Attachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return null;
        }
        java.util.List<cn.szenith.ai.domain.platform.model.TurnAttachment> result = new java.util.ArrayList<>();
        for (KernelAppendTurnRequest.Attachment attachment : attachments) {
            if (attachment == null || attachment.getDataBase64() == null || attachment.getDataBase64().isBlank()) {
                continue;
            }
            String mimeType = attachment.getMimeType() == null || attachment.getMimeType().isBlank()
                    ? "application/octet-stream" : attachment.getMimeType();
            result.add(cn.szenith.ai.domain.platform.model.TurnAttachment.builder()
                    .name(attachment.getName())
                    .mimeType(mimeType)
                    .dataBase64(attachment.getDataBase64())
                    .build());
        }
        return result.isEmpty() ? null : result;
    }

    private static <T> Response<T> ok(T data) {
        return Response.<T>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(data)
                .build();
    }

    private static <T> Response<T> fail(String info) {
        return Response.<T>builder()
                .code(ResponseCode.UN_ERROR.getCode())
                .info(info)
                .build();
    }
}
