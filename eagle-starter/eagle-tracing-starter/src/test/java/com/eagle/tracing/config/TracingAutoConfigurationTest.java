package com.eagle.tracing.config;

import com.eagle.tracing.properties.TracingProperties;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.samplers.SamplingDecision;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link TracingAutoConfiguration} 自动配置测试。
 */
@DisplayName("TracingAutoConfiguration")
class TracingAutoConfigurationTest {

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
        return provider.getSampler()
                .shouldSample(
                        Context.root(),
                        "00000000000000000000000000000001",
                        "test-span",
                        SpanKind.INTERNAL,
                        Attributes.empty(),
                        List.of())
                .getDecision();
    }
}
