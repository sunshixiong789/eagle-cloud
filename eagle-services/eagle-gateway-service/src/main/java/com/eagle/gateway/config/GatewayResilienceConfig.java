package com.eagle.gateway.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JCircuitBreakerFactory;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JConfigBuilder;
import org.springframework.cloud.client.circuitbreaker.Customizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 网关路由熔断与限时默认配置（Resilience4j）。
 *
 * <p>默认 {@link TimeLimiterConfig} 超时为 1 秒，低于下游代理读超时（30 秒），
 * 因此必须显式放宽至 35 秒，避免慢接口被 TimeLimiter 提前掐断。
 *
 * @author eagle
 */
@Configuration(proxyBeanMethods = false)
public class GatewayResilienceConfig {

    private static final Duration TIME_LIMITER_TIMEOUT = Duration.ofSeconds(35);
    private static final int SLIDING_WINDOW_SIZE = 40;
    private static final int MINIMUM_NUMBER_OF_CALLS = 20;
    private static final float FAILURE_RATE_THRESHOLD = 50.0f;
    private static final Duration WAIT_DURATION_IN_OPEN_STATE = Duration.ofSeconds(15);
    private static final int HALF_OPEN_CALLS = 5;

    /**
     * 为所有路由熔断器注册默认配置。
     *
     * @return {@link Resilience4JCircuitBreakerFactory} 定制器
     */
    @Bean
    public Customizer<Resilience4JCircuitBreakerFactory> gatewayDefaultCircuitBreakerCustomizer() {
        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .slidingWindowType(SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(SLIDING_WINDOW_SIZE)
                .minimumNumberOfCalls(MINIMUM_NUMBER_OF_CALLS)
                .failureRateThreshold(FAILURE_RATE_THRESHOLD)
                .waitDurationInOpenState(WAIT_DURATION_IN_OPEN_STATE)
                .permittedNumberOfCallsInHalfOpenState(HALF_OPEN_CALLS)
                .build();
        TimeLimiterConfig tlConfig = TimeLimiterConfig.custom()
                .timeoutDuration(TIME_LIMITER_TIMEOUT)
                .build();
        return factory -> factory.configureDefault(id -> new Resilience4JConfigBuilder(id)
                .circuitBreakerConfig(cbConfig)
                .timeLimiterConfig(tlConfig)
                .build());
    }
}
