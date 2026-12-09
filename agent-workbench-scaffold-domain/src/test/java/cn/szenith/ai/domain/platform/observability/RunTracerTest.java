package cn.szenith.ai.domain.platform.observability;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunTracerTest {

    @Test
    void recordsSpanNameAndAttributes() {
        RecordingRunTracer tracer = new RecordingRunTracer();
        try (RunTracer.Span span = tracer.start("agent.run", Map.of("runId", "r1"))) {
            span.event("artifact.created");
            span.attribute("errorCode", "DANGLING_EDGE");
        }

        assertEquals(1, tracer.spans.size());
        RecordingRunTracer.RecordedSpan recorded = tracer.first();
        assertEquals("agent.run", recorded.name);
        assertEquals("r1", recorded.attributes.get("runId"));
        assertEquals("DANGLING_EDGE", recorded.attributes.get("errorCode"));
        assertTrue(recorded.events.contains("artifact.created"));
        assertTrue(recorded.closed);
    }

    @Test
    void noopTracerAcceptsEverything() {
        try (RunTracer.Span span = RunTracer.NOOP.start("agent.run", Map.of())) {
            span.attribute("k", "v");
            span.event("e");
            span.error(new RuntimeException("boom"));
        }
        // 不抛异常即通过
    }
}
