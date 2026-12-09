package cn.szenith.ai.domain.platform.observability;

import cn.szenith.ai.domain.platform.model.AgentEvent;
import cn.szenith.ai.domain.platform.model.KernelStatus;
import cn.szenith.ai.domain.platform.model.Run;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RunMetricsTest {

    @Test
    void sumsUsageAcrossEventsAndComputesDuration() {
        Run run = Run.builder().startedAt(1_000).endedAt(4_500).build();
        List<AgentEvent> events = List.of(
                event(KernelStatus.EVENT_RUN_STARTED, "{}"),
                event(KernelStatus.EVENT_USAGE, "{\"promptTokens\":100,\"candidatesTokens\":40,\"totalTokens\":140}"),
                event(KernelStatus.EVENT_USAGE, "{\"promptTokens\":20,\"candidatesTokens\":10,\"totalTokens\":30}"),
                event(KernelStatus.EVENT_TOOL_CALL, "{\"name\":\"search\"}"),
                event(KernelStatus.EVENT_ARTIFACT_CREATED, "{\"type\":\"drawio_xml\"}"),
                event(KernelStatus.EVENT_RUN_COMPLETED, "{\"status\":\"ok\"}"));

        RunMetrics metrics = RunMetrics.of(run, events);

        assertEquals(120, metrics.getPromptTokens());
        assertEquals(50, metrics.getCandidatesTokens());
        assertEquals(170, metrics.getTotalTokens());
        // 上下文占用取「单次调用最大 prompt」，而不是累加（100 vs 20 → 100）
        assertEquals(100, metrics.getContextTokens());
        assertEquals(3_500, metrics.getDurationMs());
        assertEquals(6, metrics.getEventCount());
        assertEquals(1, metrics.getToolCalls());
        assertEquals(1, metrics.getArtifactCount());
    }

    @Test
    void fallsBackToPromptPlusCandidatesWhenTotalMissing() {
        List<AgentEvent> events = List.of(
                event(KernelStatus.EVENT_USAGE, "{\"promptTokens\":7,\"candidatesTokens\":3}"));
        assertEquals(10, RunMetrics.of(null, events).getTotalTokens());
        // 没有多次调用时，contextTokens 等于唯一一次 prompt
        assertEquals(7, RunMetrics.of(null, events).getContextTokens());
    }

    @Test
    void malformedPayloadDoesNotBreakAggregation() {
        List<AgentEvent> events = List.of(
                event(KernelStatus.EVENT_USAGE, "not-json"),
                event(KernelStatus.EVENT_USAGE, "{\"totalTokens\":12}"));
        assertEquals(12, RunMetrics.of(null, events).getTotalTokens());
    }

    private static AgentEvent event(String type, String payload) {
        return AgentEvent.builder().type(type).payloadJson(payload).build();
    }
}
