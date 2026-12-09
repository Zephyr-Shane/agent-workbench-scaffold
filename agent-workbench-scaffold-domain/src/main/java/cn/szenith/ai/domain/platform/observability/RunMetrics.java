package cn.szenith.ai.domain.platform.observability;

import cn.szenith.ai.domain.platform.model.AgentEvent;
import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.model.Run;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * 从事件日志聚合单个 run 的成本/延迟指标（ADR-006，P4-10）。
 *
 * <p>事件日志是唯一真相，因此指标也是投影：不需要额外的指标表，
 * 查询时按 run 的事件计算即可。</p>
 */
public final class RunMetrics {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String runId;
    private final String turnId;
    private final String status;
    private final long promptTokens;
    private final long candidatesTokens;
    private final long totalTokens;
    /**
     * 本轮「上下文实际占用」：单次模型调用里最大的 prompt tokens。
     *
     * <p>与 {@link #promptTokens} 的区别：后者是整轮所有模型调用的 prompt 之和
     * （多 agent 串行时会翻几倍，是账单口径）；上下文窗口占用要看的是「一次调用
     * 真正塞进去多少」，因此取单次最大值，而不是累加。前端上下文占比用它。</p>
     */
    private final long contextTokens;
    private final long durationMs;
    private final int eventCount;
    private final int toolCalls;
    private final int artifactCount;

    private RunMetrics(String runId, String turnId, String status,
                       long promptTokens, long candidatesTokens, long totalTokens, long contextTokens,
                       long durationMs, int eventCount, int toolCalls, int artifactCount) {
        this.runId = runId;
        this.turnId = turnId;
        this.status = status;
        this.promptTokens = promptTokens;
        this.candidatesTokens = candidatesTokens;
        this.totalTokens = totalTokens;
        this.contextTokens = contextTokens;
        this.durationMs = durationMs;
        this.eventCount = eventCount;
        this.toolCalls = toolCalls;
        this.artifactCount = artifactCount;
    }

    public static RunMetrics of(Run run, List<AgentEvent> events) {
        long prompt = 0;
        long candidates = 0;
        long total = 0;
        // 单次调用里最大的 prompt tokens = 本轮上下文窗口真实占用
        long context = 0;
        int toolCalls = 0;
        int artifacts = 0;
        for (AgentEvent event : events) {
            if (KernelStatus.EVENT_USAGE.equals(event.getType())) {
                JsonNode payload = read(event.getPayloadJson());
                long eventPrompt = payload.path("promptTokens").asLong(0);
                prompt += eventPrompt;
                candidates += payload.path("candidatesTokens").asLong(0);
                total += payload.path("totalTokens").asLong(0);
                if (eventPrompt > context) {
                    context = eventPrompt;
                }
            } else if (KernelStatus.EVENT_TOOL_CALL.equals(event.getType())) {
                toolCalls++;
            } else if (KernelStatus.EVENT_ARTIFACT_CREATED.equals(event.getType())) {
                artifacts++;
            }
        }
        // usage 缺失 totalTokens 时退回 prompt + candidates
        if (total == 0) {
            total = prompt + candidates;
        }
        // usage 完全缺失时（模型网关没回 usage），上下文占用退化为累加值，至少不为 0
        if (context == 0) {
            context = prompt;
        }
        long duration = run == null ? 0 : Math.max(0, run.getEndedAt() - run.getStartedAt());
        return new RunMetrics(
                run == null ? null : run.getId(),
                run == null ? null : run.getTurnId(),
                run == null ? null : run.getStatus(),
                prompt, candidates, total, context, duration, events.size(), toolCalls, artifacts);
    }

    private static JsonNode read(String json) {
        try {
            return json == null || json.isBlank() ? JSON.createObjectNode() : JSON.readTree(json);
        } catch (Exception e) {
            return JSON.createObjectNode();
        }
    }

    public String getRunId() {
        return runId;
    }

    public String getTurnId() {
        return turnId;
    }

    public String getStatus() {
        return status;
    }

    public long getPromptTokens() {
        return promptTokens;
    }

    public long getCandidatesTokens() {
        return candidatesTokens;
    }

    public long getTotalTokens() {
        return totalTokens;
    }

    public long getContextTokens() {
        return contextTokens;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public int getEventCount() {
        return eventCount;
    }

    public int getToolCalls() {
        return toolCalls;
    }

    public int getArtifactCount() {
        return artifactCount;
    }
}
