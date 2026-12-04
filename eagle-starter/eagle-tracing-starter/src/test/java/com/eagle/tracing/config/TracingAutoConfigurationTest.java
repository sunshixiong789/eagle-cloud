package com.eagle.tracing.config;

import com.eagle.tracing.properties.TracingProperties;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporterBuilder;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.SamplingDecision;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link TracingAutoConfiguration} 自动配置测试。
 */
@DisplayName("TracingAutoConfiguration")
class TracingAutoConfigurationTest {

    private static final String TRACE_ID = "00000000000000000000000000000001";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    OpenTelemetrySdkAutoConfiguration.class,
                    OpenTelemetryTracingAutoConfiguration.class,
                    MicrometerTracingAutoConfiguration.class,
                    TracingAutoConfiguration.class));

    @Test
    @DisplayName("默认配置下由 Boot OTel/Micrometer 装配 Tracer 与单个 DefaultTracingObservationHandler")
    void shouldRegisterTracingBeansWithoutOtlpByDefault() {
        contextRunner.run(context -> {
            assertThat(context)
                    .hasSingleBean(Tracer.class)
                    .hasSingleBean(SdkTracerProvider.class)
                    .hasSingleBean(DefaultTracingObservationHandler.class)
                    .hasSingleBean(TracingProperties.class)
                    .doesNotHaveBean(OtlpHttpSpanExporter.class);
            SdkTracerProvider provider = context.getBean(SdkTracerProvider.class);
            assertThat(sampleDecision(provider)).isEqualTo(SamplingDecision.RECORD_AND_SAMPLE);
        });
    }

    @Test
    @DisplayName("eagle.tracing.otlp.endpoint 为空串时不激活 OTLP 导出器")
    void shouldNotRegisterOtlpExporterWhenEndpointIsBlank() {
        contextRunner
                .withPropertyValues("eagle.tracing.otlp.endpoint=   ")
                .run(context -> assertThat(context).doesNotHaveBean(OtlpHttpSpanExporter.class));
    }

    @Test
    @DisplayName("eagle.tracing.sampling-probability=0.0 时关闭采样")
    void shouldApplySamplingProbabilityZero() {
        contextRunner
                .withPropertyValues("eagle.tracing.sampling-probability=0.0")
                .run(context -> {
                    SdkTracerProvider provider = context.getBean(SdkTracerProvider.class);
                    assertThat(sampleDecision(provider)).isEqualTo(SamplingDecision.DROP);
                });
    }

    @ParameterizedTest
    @CsvSource({"0.0, true, RECORD_AND_SAMPLE", "1.0, false, DROP"})
    @DisplayName("已有远程父 Span 时继承父采样决策")
    void shouldPreserveParentSamplingWhenContinuingRemoteTrace(
            String rootSamplingProbability, boolean parentSampled, SamplingDecision expected) {
        TraceFlags flags = parentSampled ? TraceFlags.getSampled() : TraceFlags.getDefault();
        SpanContext parent = SpanContext.createFromRemoteParent(
                TRACE_ID, "0000000000000001", flags, TraceState.getDefault());
        Context parentContext = Context.root().with(Span.wrap(parent));

        contextRunner.withPropertyValues("eagle.tracing.sampling-probability=" + rootSamplingProbability)
                .run(context -> {
                    var provider = context.getBean(SdkTracerProvider.class);
                    assertThat(sampleDecision(provider, parentContext)).isEqualTo(expected);
                });
    }

    @Test
    @DisplayName("应用已有 SpanExporter 时即使配置 OTLP 地址也保留应用实现")
    void shouldKeepCustomExporterWhenApplicationProvidesOne() {
        SpanExporter exporter = mock(SpanExporter.class);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TracingAutoConfiguration.class))
                .withBean(SpanExporter.class, () -> exporter)
                .withPropertyValues("eagle.tracing.otlp.endpoint=http://tracing.example/v1/traces")
                .run(context -> {
                    assertThat(context).hasSingleBean(SpanExporter.class).doesNotHaveBean(OtlpHttpSpanExporter.class);
                    assertThat(context.getBean(SpanExporter.class)).isSameAs(exporter);
                });
    }

    @Test
    @DisplayName("配置 otlp endpoint 时装配 OtlpHttpSpanExporter 并绑定采样率、超时与压缩属性")
    void shouldRegisterOtlpExporterWhenEndpointConfigured() {
        contextRunner
                .withPropertyValues(
                        "eagle.tracing.otlp.endpoint=http://127.0.0.1:4318/v1/traces",
                        "eagle.tracing.otlp.timeout=5s",
                        "eagle.tracing.otlp.compression=none",
                        "eagle.tracing.otlp.headers.Authorization=Bearer demo-token",
                        "eagle.tracing.sampling-probability=0.1")
                .run(context -> {
                    assertThat(context).hasSingleBean(OtlpHttpSpanExporter.class);
                    TracingProperties properties = context.getBean(TracingProperties.class);
                    assertThat(properties.getOtlp().getEndpoint())
                            .isEqualTo("http://127.0.0.1:4318/v1/traces");
                    assertThat(properties.getOtlp().getTimeout()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(properties.getOtlp().getCompression()).isEqualTo("none");
                    assertThat(properties.getOtlp().getHeaders()).containsEntry("Authorization", "Bearer demo-token");
                    assertThat(properties.getSamplingProbability()).isEqualTo(0.1f);
                });
    }

    @Test
    @DisplayName("导出器实际收到配置的端点、超时、压缩和请求头")
    void shouldPassOtlpOptionsWhenBuildingExporter() {
        String endpoint = "http://tracing.example/v1/traces";
        var properties = new TracingProperties();
        properties.getOtlp().setEndpoint(endpoint);
        properties.getOtlp().setTimeout(Duration.ofSeconds(7));
        properties.getOtlp().setCompression("none");
        properties.getOtlp().getHeaders().put("X-Trace-Source", "fixture");
        var builder = mock(OtlpHttpSpanExporterBuilder.class, RETURNS_SELF);
        var exporter = mock(OtlpHttpSpanExporter.class);
        when(builder.build()).thenReturn(exporter);

        try (var factory = mockStatic(OtlpHttpSpanExporter.class)) {
            factory.when(OtlpHttpSpanExporter::builder).thenReturn(builder);

            var configured = new TracingAutoConfiguration.OtlpConfiguration()
                    .eagleOtlpHttpSpanExporter(properties);

            assertThat(configured).isSameAs(exporter);
            verify(builder).setEndpoint(endpoint);
            verify(builder).setTimeout(Duration.ofSeconds(7));
            verify(builder).setCompression("none");
            verify(builder).addHeader("X-Trace-Source", "fixture");
        }
    }

    @Test
    @DisplayName("缺少 MicrometerTracingAutoConfiguration 时回退注册 DefaultTracingObservationHandler")
    void shouldFallbackRegisterObservationHandlerWhenBootTracingAbsent() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TracingAutoConfiguration.class))
                .withBean(Tracer.class, () -> mock(Tracer.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(DefaultTracingObservationHandler.class));
    }

    @Test
    @DisplayName("类路径包含 PrometheusMeterRegistry 指标注册表")
    void shouldProvidePrometheusMeterRegistryOnClasspath() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        try {
            registry.counter("eagle.tracing.smoke.counter").increment();
            assertThat(registry.scrape()).contains("eagle_tracing_smoke_counter_total");
        } finally {
            registry.close();
        }
    }

    @Test
    @DisplayName("compression 为空串时跳过压缩设置，直接传入空白 endpoint 会抛出异常")
    void shouldHandleBlankCompressionAndRejectBlankDirectCall() {
        contextRunner
                .withPropertyValues(
                        "eagle.tracing.otlp.endpoint=http://127.0.0.1:4318/v1/traces",
                        "eagle.tracing.otlp.compression=")
                .run(context -> {
                    assertThat(context).hasSingleBean(OtlpHttpSpanExporter.class);
                    context.getBean(OtlpHttpSpanExporter.class).close();
                });

        TracingProperties blankProps = new TracingProperties();
        blankProps.getOtlp().setEndpoint(" ");
        TracingAutoConfiguration.OtlpConfiguration otlpConfig = new TracingAutoConfiguration.OtlpConfiguration();
        assertThatThrownBy(() -> otlpConfig.eagleOtlpHttpSpanExporter(blankProps))
                .isInstanceOf(IllegalStateException.class);
    }

    private static SamplingDecision sampleDecision(SdkTracerProvider provider) {
        return sampleDecision(provider, Context.root());
    }

    private static SamplingDecision sampleDecision(SdkTracerProvider provider, Context parent) {
        return provider.getSampler()
                .shouldSample(
                        parent,
                        TRACE_ID,
                        "test-span",
                        SpanKind.INTERNAL,
                        Attributes.empty(),
                        List.of())
                .getDecision();
    }
}
