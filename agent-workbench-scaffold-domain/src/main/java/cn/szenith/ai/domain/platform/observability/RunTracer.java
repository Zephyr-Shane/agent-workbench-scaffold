package cn.szenith.ai.domain.platform.observability;

import java.util.Map;

/**
 * 极简 trace 抽象（ADR-006）。
 *
 * <p>内核只依赖这个接口，不直接依赖 OpenTelemetry；实现放在 infrastructure，
 * 换 exporter / 关掉观测都只改装配，不改内核。</p>
 */
public interface RunTracer {

    /**
     * 开启一个 span，返回可用于结束的句柄。
     */
    Span start(String name, Map<String, String> attributes);

    /** 空实现：不做任何观测，供单测与未启用 OTel 时使用 */
    RunTracer NOOP = new RunTracer() {
        @Override
        public Span start(String name, Map<String, String> attributes) {
            return Span.NOOP;
        }
    };

    interface Span extends AutoCloseable {

        Span NOOP = new Span() {
            @Override
            public void attribute(String key, String value) {
                // no-op
            }

            @Override
            public void event(String name) {
                // no-op
            }

            @Override
            public void error(Throwable error) {
                // no-op
            }

            @Override
            public void close() {
                // no-op
            }
        };

        void attribute(String key, String value);

        void event(String name);

        void error(Throwable error);

        @Override
        void close();
    }
}
