package cn.szenith.ai.infrastructure.adapter.observability;

import cn.szenith.ai.domain.platform.observability.RunTracer;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;

import java.util.Map;

/**
 * OTel 实现的 {@link RunTracer}。
 *
 * <p>属性名遵循 GenAI semconv（{@code gen_ai.usage.*}）与平台自定义 ID
 * （{@code workspaceId/conversationId/turnId/runId/agentId}），见 ADR-006。</p>
 *
 * <p>没有配置 exporter 时传入 {@link OpenTelemetry#noop()}，不会产生任何开销。</p>
 */
public class OtelRunTracer implements RunTracer {

    private final Tracer tracer;

    public OtelRunTracer(OpenTelemetry openTelemetry) {
        this.tracer = openTelemetry.getTracer("ai-agent-platform");
    }

    @Override
    public RunTracer.Span start(String name, Map<String, String> attributes) {
        io.opentelemetry.api.trace.Span span = tracer.spanBuilder(name).startSpan();
        if (attributes != null) {
            attributes.forEach((key, value) -> {
                if (key != null && value != null) {
                    span.setAttribute(key, value);
                }
            });
        }
        Scope scope = span.makeCurrent();
        return new SpanHandle(span, scope);
    }

    /**
     * OTel span + current scope 的句柄。close 时先关 scope 再结束 span，
     * 保证子 span 与日志能挂到正确的父上下文上。
     */
    private static final class SpanHandle implements RunTracer.Span {

        private final io.opentelemetry.api.trace.Span span;
        private final Scope scope;

        private SpanHandle(io.opentelemetry.api.trace.Span span, Scope scope) {
            this.span = span;
            this.scope = scope;
        }

        @Override
        public void attribute(String key, String value) {
            if (key != null && value != null) {
                span.setAttribute(key, value);
            }
        }

        @Override
        public void event(String name) {
            if (name != null) {
                span.addEvent(name);
            }
        }

        @Override
        public void error(Throwable error) {
            if (error != null) {
                span.recordException(error);
            }
            span.setStatus(StatusCode.ERROR);
        }

        @Override
        public void close() {
            try {
                scope.close();
            } finally {
                span.end();
            }
        }
    }

    /**
     * 便于日志/调试的属性 key 常量（与 span 内使用的字符串保持一致）。
     */
    public static final class Keys {
        public static final AttributeKey<String> WORKSPACE_ID = AttributeKey.stringKey("workspaceId");
        public static final AttributeKey<String> RUN_ID = AttributeKey.stringKey("runId");

        private Keys() {
        }
    }
}
