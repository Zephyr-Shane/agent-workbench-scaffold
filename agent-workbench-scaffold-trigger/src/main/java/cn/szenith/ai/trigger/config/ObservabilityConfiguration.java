package cn.szenith.ai.trigger.config;

import cn.szenith.ai.domain.platform.observability.RunTracer;
import cn.szenith.ai.infrastructure.adapter.observability.OtelRunTracer;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.semconv.ServiceAttributes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 可观测性装配（ADR-006）。
 *
 * <p>默认关闭（{@code platform.observability.enabled=false}），此时只装配
 * {@link RunTracer#NOOP}，不初始化 SDK，也没有网络开销。打开后按 OTLP/HTTP 导出到
 * Jaeger / Phoenix / 任意 OTLP 后端。</p>
 */
@Configuration
public class ObservabilityConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ObservabilityConfiguration.class);

    /**
     * 已初始化的 provider；关闭时由 {@link #shutdown()} 负责 flush + close。
     * OpenTelemetry 接口本身没有 close()，不能直接靠 destroyMethod。
     */
    private volatile SdkTracerProvider provider;

    @Bean
    public OpenTelemetry openTelemetry(
            @Value("${platform.observability.enabled:false}") boolean enabled,
            @Value("${platform.observability.otlp-endpoint:http://127.0.0.1:4318/v1/traces}") String endpoint,
            @Value("${platform.observability.service-name:ai-agent-platform}") String serviceName,
            @Value("${platform.observability.export-timeout-ms:5000}") long exportTimeoutMs) {
        if (!enabled) {
            return OpenTelemetry.noop();
        }
        Resource resource = Resource.getDefault().merge(
                Resource.create(Attributes.of(ServiceAttributes.SERVICE_NAME, serviceName)));

        OtlpHttpSpanExporter exporter = OtlpHttpSpanExporter.builder()
                .setEndpoint(endpoint)
                .setTimeout(Duration.ofMillis(exportTimeoutMs))
                .build();

        SdkTracerProvider tracerProvider = SdkTracerProvider.builder()
                .setResource(resource)
                // 批量导出：避免每条 run 一个同步请求
                .addSpanProcessor(BatchSpanProcessor.builder(exporter).build())
                .build();
        this.provider = tracerProvider;

        OpenTelemetrySdk sdk = OpenTelemetrySdk.builder()
                .setTracerProvider(tracerProvider)
                .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                .buildAndRegisterGlobal();

        log.info("OTel 已启用，导出到 {}（service={}）", endpoint, serviceName);
        return sdk;
    }

    @Bean
    public RunTracer runTracer(OpenTelemetry openTelemetry) {
        return new OtelRunTracer(openTelemetry);
    }

    /**
     * 应用关闭时 flush 未导出的 span，避免最后一批 trace 丢失。
     */
    @jakarta.annotation.PreDestroy
    public void shutdown() {
        SdkTracerProvider current = provider;
        if (current != null) {
            current.close();
            provider = null;
        }
    }
}
