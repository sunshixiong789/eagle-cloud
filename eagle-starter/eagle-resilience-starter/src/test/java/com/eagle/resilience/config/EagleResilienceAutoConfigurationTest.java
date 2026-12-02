package com.eagle.resilience.config;

import com.eagle.resilience.aspect.RateLimitAspect;
import com.eagle.resilience.properties.ResilienceProperties;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.RetryRegistry;
import io.github.resilience4j.timelimiter.TimeLimiterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link EagleResilienceAutoConfiguration} 与 {@link EagleRateLimitAutoConfiguration} 自动配置测试。
 */
@DisplayName("EagleResilienceAutoConfiguration")
class EagleResilienceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    EagleResilienceAutoConfiguration.class,
                    EagleRateLimitAutoConfiguration.class));

    @Test
    @DisplayName("默认装配全部 Resilience4j Registry 与 RateLimitAspect")
    void shouldRegisterAllResilienceBeans() {
        contextRunner
                .withPropertyValues(
                        "eagle.resilience.circuit-breaker.failure-rate-threshold=60",
                        "eagle.resilience.retry.max-attempts=4",
                        "eagle.resilience.retry.exponential-backoff-multiplier=1.0",
                        "eagle.resilience.time-limiter.timeout-duration=3s")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(CircuitBreakerRegistry.class)
                            .hasSingleBean(RetryRegistry.class)
                            .hasSingleBean(TimeLimiterRegistry.class)
                            .hasSingleBean(RateLimiterRegistry.class)
                            .hasSingleBean(BulkheadRegistry.class)
                            .hasSingleBean(RateLimitAspect.class)
                            .hasSingleBean(ResilienceProperties.class);

                    CircuitBreakerRegistry cbRegistry = context.getBean(CircuitBreakerRegistry.class);
                    assertThat(cbRegistry.getDefaultConfig().getFailureRateThreshold()).isEqualTo(60f);

                    RetryRegistry retryRegistry = context.getBean(RetryRegistry.class);
                    assertThat(retryRegistry.getDefaultConfig().getMaxAttempts()).isEqualTo(4);
                    assertThat(retryRegistry.getDefaultConfig().getIntervalBiFunction().apply(1, null))
                            .isEqualTo(500L);

                    TimeLimiterRegistry tlRegistry = context.getBean(TimeLimiterRegistry.class);
                    assertThat(tlRegistry.getDefaultConfig().getTimeoutDuration()).hasSeconds(3);
                });
    }

    @Test
    @DisplayName("允许业务方自定义 RateLimiterRegistry 和 RateLimitAspect 覆盖默认装配")
    void shouldAllowCustomRateLimitBeansToOverrideDefaults() {
        RateLimiterRegistry customRegistry = RateLimiterRegistry.ofDefaults();
        RateLimitAspect customAspect = new RateLimitAspect(customRegistry, BulkheadRegistry.ofDefaults());

        contextRunner
                .withBean(RateLimiterRegistry.class, () -> customRegistry)
                .withBean(RateLimitAspect.class, () -> customAspect)
                .run(context -> {
                    assertThat(context).hasSingleBean(RateLimiterRegistry.class);
                    assertThat(context.getBean(RateLimiterRegistry.class)).isSameAs(customRegistry);
                    assertThat(context).hasSingleBean(RateLimitAspect.class);
                    assertThat(context.getBean(RateLimitAspect.class)).isSameAs(customAspect);
                    assertThat(context).hasSingleBean(BulkheadRegistry.class);
                });
    }
}
