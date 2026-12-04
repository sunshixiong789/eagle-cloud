package com.eagle.common.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link BusinessMetrics} 单元测试。
 */
@DisplayName("BusinessMetrics 通用指标封装")
class BusinessMetricsTest {

    private SimpleMeterRegistry registry;
    private BusinessMetrics businessMetrics;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        businessMetrics = new BusinessMetrics(registry);
    }

    @Nested
    @DisplayName("通用计数器 increment")
    class GenericCounter {

        @Test
        @DisplayName("按名称与低基数 tag 注册并累加 Counter")
        void shouldRegisterAndAccumulateGenericCounter() {
            businessMetrics.increment("auth.login", "channel", "app");
            businessMetrics.increment("auth.login", "channel", "app");
            businessMetrics.increment("auth.login", "channel", "web");

            Counter appCounter = registry.find("eagle.auth.login").tag("channel", "app").counter();
            Counter webCounter = registry.find("eagle.auth.login").tag("channel", "web").counter();

            assertThat(appCounter).isNotNull();
            assertThat(webCounter).isNotNull();
            assertThat(appCounter.count()).isEqualTo(2.0);
            assertThat(webCounter.count()).isEqualTo(1.0);
        }
    }

    @Nested
    @DisplayName("治理计数器")
    class GovernanceCounters {

        @Test
        @DisplayName("记录限流与熔断指标")
        void shouldRecordRateLimitedAndCircuitBreaker() {
            businessMetrics.incrementRateLimited("user-api");
            businessMetrics.incrementCircuitBreaker("auth-service");

            Counter rateLimited = registry.find("eagle.rate.limited").tag("resource", "user-api").counter();
            Counter circuitBreaker = registry.find("eagle.circuit.breaker").tag("service", "auth-service").counter();

            assertThat(rateLimited).isNotNull();
            assertThat(circuitBreaker).isNotNull();
            assertThat(rateLimited.count()).isEqualTo(1.0);
            assertThat(circuitBreaker.count()).isEqualTo(1.0);
        }
    }

    @Nested
    @DisplayName("计时器 startTimer / recordDuration")
    class TimerOperations {

        @Test
        @DisplayName("记录 Timer.Sample 耗时（含带 tag 重载）与毫秒直记")
        void shouldRecordDurationForAllOverloads() {
            Timer.Sample sample1 = businessMetrics.startTimer();
            businessMetrics.recordDuration("sync.dispatch", sample1);

            Timer.Sample sample2 = businessMetrics.startTimer();
            businessMetrics.recordDuration("remote.call", sample2, "target", "auth");

            businessMetrics.recordDuration("batch.flush", 150L);

            Optional<Meter> plainTimer = registry.getMeters().stream()
                    .filter(m -> m.getId().getName().equals("eagle.sync.dispatch"))
                    .findFirst();
            Timer taggedTimer = registry.find("eagle.remote.call").tag("target", "auth").timer();
            Optional<Meter> millisTimer = registry.getMeters().stream()
                    .filter(m -> m.getId().getName().equals("eagle.batch.flush"))
                    .findFirst();

            assertThat(plainTimer).isPresent();
            assertThat(taggedTimer).isNotNull();
            assertThat(taggedTimer.count()).isEqualTo(1L);
            assertThat(millisTimer).isPresent();
        }
    }
}
