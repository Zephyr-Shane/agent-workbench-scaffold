package cn.szenith.ai.domain.platform.observability;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 测试用 tracer：只记录 span，不依赖 OTel SDK。可跨测试类复用。
 */
public final class RecordingRunTracer implements RunTracer {

    public final List<RecordedSpan> spans = new ArrayList<>();

    @Override
    public Span start(String name, Map<String, String> attributes) {
        RecordedSpan span = new RecordedSpan(name);
        if (attributes != null) {
            span.attributes.putAll(attributes);
        }
        spans.add(span);
        return span;
    }

    public RecordedSpan first() {
        return spans.isEmpty() ? null : spans.get(0);
    }

    public static final class RecordedSpan implements RunTracer.Span {

        public final String name;
        public final Map<String, String> attributes = new LinkedHashMap<>();
        public final List<String> events = new ArrayList<>();
        public Throwable error;
        public boolean closed;

        RecordedSpan(String name) {
            this.name = name;
        }

        @Override
        public void attribute(String key, String value) {
            attributes.put(key, value);
        }

        @Override
        public void event(String name) {
            events.add(name);
        }

        @Override
        public void error(Throwable error) {
            this.error = error;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
