package com.eagle.tracing.config;

import com.eagle.tracing.properties.TracingProperties;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporterBuilder;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.SdkTracerProviderBuilderCustomizer;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * 分布式链路追踪自动配置（OpenTelemetry / W3C TraceContext / OTLP）。
 *
 * <p>集成 Micrometer Tracing + OpenTelemetry SDK + OTLP HTTP Exporter，提供：
 * <ul>
 *   <li>{@link SdkTracerProviderBuilderCustomizer}（将 {@code eagle.tracing.sampling-probability} 接入 OpenTelemetry 采样器）</li>
 *   <li>{@link OtlpHttpSpanExporter}（当 {@code eagle.tracing.otlp.endpoint} 非空时按需激活并由 Boot 自动挂入 {@code BatchSpanProcessor}）</li>
 *   <li>{@link DefaultTracingObservationHandler}（回退注册，Boot Tracing 存在时由其提供）</li>
 * </ul>
 *
 * @author eagle
 */
@Slf4j
@AutoConfiguration(
        after = {
                OpenTelemetrySdkAutoConfiguration.class,
                OpenTelemetryTracingAutoConfiguration.class,
                MicrometerTracingAutoConfiguration.class
        }
)
@ConditionalOnClass(Tracer.class)
@EnableConfigurationProperties(TracingProperties.class)
public class TracingAutoConfiguration {

    /**
     * 将 {@code eagle.tracing.sampling-probability} 接入 Boot 的 OpenTelemetry 自动配置。
     */
    @Bean
    @ConditionalOnClass(SdkTracerProviderBuilderCustomizer.class)
    @ConditionalOnMissingBean(name = "eagleTracingSamplerCustomizer")
    public SdkTracerProviderBuilderCustomizer eagleTracingSamplerCustomizer(TracingProperties properties) {
        Sampler sampler = Sampler.parentBased(Sampler.traceIdRatioBased(properties.getSamplingProbability()));
        return builder -> builder.setSampler(sampler);
    }

    /**
     * 回退注册 DefaultTracingObservationHandler。
     * 当 spring-boot-micrometer-tracing 存在时，Spring Boot 的
     * MicrometerTracingAutoConfiguration 已注册此 Bean，此处不重复创建。
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(Tracer.class)
    public DefaultTracingObservationHandler defaultTracingObservationHandler(Tracer tracer) {
        return new DefaultTracingObservationHandler(tracer);
    }

    /**
     * OTLP HTTP/protobuf Span 导出配置，仅在 {@code eagle.tracing.otlp.endpoint} 配置且非空白时激活。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(OtlpHttpSpanExporter.class)
    @Conditional(NonBlankOtlpEndpointCondition.class)
    static class OtlpConfiguration {

        /**
         * OTLP HTTP SpanExporter，关闭应用上下文时由 Spring 自动调用 {@code SpanExporter.close()} 刷新并释放资源。
         */
        @Bean
        @ConditionalOnMissingBean(SpanExporter.class)
        public OtlpHttpSpanExporter eagleOtlpHttpSpanExporter(TracingProperties properties) {
            TracingProperties.Otlp otlp = properties.getOtlp();
            String endpoint = otlp.getEndpoint();
            if (endpoint == null || endpoint.isBlank()) {
                throw new IllegalStateException("eagle.tracing.otlp.endpoint must not be blank when OtlpConfiguration is active");
            }
            OtlpHttpSpanExporterBuilder builder = OtlpHttpSpanExporter.builder()
                    .setEndpoint(endpoint)
                    .setTimeout(otlp.getTimeout());
            String compression = otlp.getCompression();
            if (!compression.isBlank()) {
                builder.setCompression(compression);
            }
            otlp.getHeaders().forEach(builder::addHeader);
            log.info("[Eagle Tracing] OTLP HTTP exporter enabled, endpoint: {}", endpoint);
            return builder.build();
        }
    }

    /**
     * 仅当 {@code eagle.tracing.otlp.endpoint} 存在且非空白字符串时匹配，
     * 防止运维占位符 {@code ${EAGLE_TRACING_OTLP_ENDPOINT:}} 解析为空串时误激活导出器。
     */
    static final class NonBlankOtlpEndpointCondition implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            String endpoint = context.getEnvironment().getProperty("eagle.tracing.otlp.endpoint");
            return endpoint != null && !endpoint.isBlank();
        }
    }
}
