package com.eagle.tracing.config;

import brave.Tracing;
import com.eagle.tracing.properties.TracingProperties;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.brave.autoconfigure.BraveAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import zipkin2.reporter.brave.AsyncZipkinSpanHandler;
import zipkin2.reporter.okhttp3.OkHttpSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link TracingAutoConfiguration} 自动配置测试。
 */
@DisplayName("TracingAutoConfiguration")
class TracingAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    BraveAutoConfiguration.class,
                    MicrometerTracingAutoConfiguration.class,
                    TracingAutoConfiguration.class));

    @Test
    @DisplayName("默认配置下由 Boot Brave/Micrometer 装配 Tracer 与单个 DefaultTracingObservationHandler")
    void shouldRegisterTracingBeansWithoutZipkinByDefault() {
        contextRunner.run(context -> {
            assertThat(context)
                    .hasSingleBean(Tracer.class)
                    .hasSingleBean(DefaultTracingObservationHandler.class)
                    .hasSingleBean(TracingProperties.class)
                    .doesNotHaveBean(OkHttpSender.class)
                    .doesNotHaveBean(AsyncZipkinSpanHandler.class);
            Tracing tracing = context.getBean(Tracing.class);
            assertThat(tracing.sampler().isSampled(1L)).isTrue();
        });
    }

    @Test
    @DisplayName("eagle.tracing.sampling-probability=0.0 时关闭采样")
    void shouldApplySamplingProbabilityZero() {
        contextRunner
                .withPropertyValues("eagle.tracing.sampling-probability=0.0")
                .run(context -> {
                    Tracing tracing = context.getBean(Tracing.class);
                    assertThat(tracing.sampler().isSampled(1L)).isFalse();
                });
    }

    @Test
    @DisplayName("配置 zipkin endpoint 时装配上报组件并绑定采样率")
    void shouldRegisterZipkinBeansWhenEndpointConfigured() {
        contextRunner
                .withPropertyValues(
                        "eagle.tracing.zipkin.endpoint=http://127.0.0.1:9411/api/v2/spans",
                        "eagle.tracing.sampling-probability=0.1")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(OkHttpSender.class)
                            .hasSingleBean(AsyncZipkinSpanHandler.class);
                    TracingProperties properties = context.getBean(TracingProperties.class);
                    assertThat(properties.getZipkin().getEndpoint())
                            .isEqualTo("http://127.0.0.1:9411/api/v2/spans");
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
}
