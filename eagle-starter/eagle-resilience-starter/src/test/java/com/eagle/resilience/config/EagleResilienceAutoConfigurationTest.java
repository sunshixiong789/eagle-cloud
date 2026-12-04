package com.eagle.resilience.config;

import com.eagle.resilience.aspect.RateLimitAspect;
import com.eagle.resilience.handler.RateLimitExceptionHandler;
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
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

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
                            .doesNotHaveBean(RateLimitExceptionHandler.class)
                            .hasSingleBean(ResilienceProperties.class);

                    CircuitBreakerRegistry cbRegistry = context.getBean(CircuitBreakerRegistry.class);
                    assertThat(cbRegistry.getDefaultConfig().getFailureRateThreshold()).isEqualTo(60f);

                    RetryRegistry retryRegistry = context.getBean(RetryRegistry.class);
                    assertThat(retryRegistry.getDefaultConfig().getMaxAttempts()).isEqualTo(4);
                    assertThat(retryRegistry.getDefaultConfig().getIntervalBiFunction().apply(1, null))
                            .isEqualTo(500L);
                    assertThat(retryRegistry.getDefaultConfig().getIntervalBiFunction().apply(3, null))
                            .isEqualTo(500L);

                    TimeLimiterRegistry tlRegistry = context.getBean(TimeLimiterRegistry.class);
                    assertThat(tlRegistry.getDefaultConfig().getTimeoutDuration()).hasSeconds(3);
                });
    }

    @Test
    @DisplayName("指数退避从基础间隔开始，按乘数增长并受最大间隔限制")
    void shouldCapRetryIntervalsWhenExponentialBackoffIsConfigured() {
        contextRunner.withPropertyValues(
                "eagle.resilience.retry.wait-duration=125ms",
                "eagle.resilience.retry.exponential-backoff-multiplier=3",
                "eagle.resilience.retry.exponential-max-wait-duration=1s"
        ).run(context -> {
            var delay = context.getBean(RetryRegistry.class).retry("catalog").getRetryConfig().getIntervalBiFunction();

            assertThat(delay.apply(1, null)).isEqualTo(125L);
            assertThat(delay.apply(2, null)).isEqualTo(375L);
            assertThat(delay.apply(3, null)).isEqualTo(1000L);
            assertThat(delay.apply(4, null)).isEqualTo(1000L);
        });
    }

    @Test
    @DisplayName("配置忽略异常时熔断器仅统计该配置之外的失败")
    void shouldCountOnlyUnignoredFailuresWhenIgnoreExceptionsAreConfigured() {
        contextRunner.withPropertyValues(
                "eagle.resilience.circuit-breaker.ignore-exceptions[0]=java.io.IOException"
        ).run(context -> {
            var breaker = context.getBean(CircuitBreakerRegistry.class).circuitBreaker("catalog");

            breaker.onError(10, TimeUnit.MILLISECONDS, new IOException("cancelled file read"));
            assertThat(breaker.getMetrics().getNumberOfBufferedCalls()).isZero();

            breaker.onError(10, TimeUnit.MILLISECONDS, new IllegalStateException("catalog unavailable"));
            assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("可以同时配置超时时间与超时后保留运行任务")
    void shouldKeepRunningFutureWhenTimeLimiterCancellationIsDisabled() {
        contextRunner.withPropertyValues(
                "eagle.resilience.time-limiter.timeout-duration=350ms",
                "eagle.resilience.time-limiter.cancel-running-future=false"
        ).run(context -> {
            var config = context.getBean(TimeLimiterRegistry.class).timeLimiter("catalog").getTimeLimiterConfig();

            assertThat(config.getTimeoutDuration()).hasMillis(350);
            assertThat(config.shouldCancelRunningFuture()).isFalse();
        });
    }

    @Test
    @DisplayName("Servlet 容器装配限流 HTTP 异常处理器")
    void shouldRegisterRateLimitExceptionHandlerWhenServletApplicationStarts() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(EagleRateLimitAutoConfiguration.class))
                .run(context -> assertThat(context).hasSingleBean(RateLimitExceptionHandler.class));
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
