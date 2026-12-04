package com.eagle.common.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;

import java.time.Duration;

/**
 * 业务指标工具类。
 *
 * <p>封装 Micrometer API，统一为指标名加上 {@code eagle.} 前缀，供 Prometheus 采集与 Grafana 展示。
 * 所有 tag 值必须使用低基数枚举，严禁将 {@code userId}、{@code orderId} 等高基数维度作为 tag。
 *
 * <p>使用示例：
 * <pre>{@code
 * Timer.Sample sample = metrics.startTimer();
 * try {
 *     // ... 业务逻辑 ...
 *     metrics.increment("biz.action.success", "channel", "app");
 * } finally {
 *     metrics.recordDuration("biz.action.duration", sample, "channel", "app");
 * }
 * }</pre>
 *
 * @author eagle
 */
@RequiredArgsConstructor
public class BusinessMetrics {

    private static final String PREFIX = "eagle.";

    private final MeterRegistry registry;

    /**
     * 累加指定名称的业务计数器（自动添加 {@code eagle.} 前缀）。
     *
     * @param name 指标名（如 {@code "auth.login.success"}）
     * @param tags 成对的低基数标签键值（{@code key1, value1, ...}）
     */
    public void increment(String name, String... tags) {
        counter(name, tags).increment();
    }

    /**
     * 记录被限流次数。
     *
     * @param resource 被限流的资源（接口或服务名）
     */
    public void incrementRateLimited(String resource) {
        counter("rate.limited", "resource", resource).increment();
    }

    /**
     * 记录熔断次数。
     *
     * @param service 发生熔断的下游服务
     */
    public void incrementCircuitBreaker(String service) {
        counter("circuit.breaker", "service", service).increment();
    }

    /**
     * 开始计时（配合 {@link #recordDuration} 使用）。
     *
     * @return 计时器样本
     */
    public Timer.Sample startTimer() {
        return Timer.start(registry);
    }

    /**
     * 记录操作耗时。
     *
     * @param operation 操作名，如 {@code "auth.token.issue"}
     * @param sample    由 {@link #startTimer()} 返回的计时器样本
     */
    public void recordDuration(String operation, Timer.Sample sample) {
        sample.stop(timer(operation));
    }

    /**
     * 记录操作耗时并附带低基数标签。
     *
     * @param operation 操作名
     * @param sample    由 {@link #startTimer()} 返回的计时器样本
     * @param tags      成对的低基数标签键值（{@code key1, value1, ...}）
     */
    public void recordDuration(String operation, Timer.Sample sample, String... tags) {
        sample.stop(timer(operation, tags));
    }

    /**
     * 直接记录耗时（单位毫秒）。
     *
     * @param operation  操作名
     * @param durationMs 耗时（毫秒）
     */
    public void recordDuration(String operation, long durationMs) {
        timer(operation).record(Duration.ofMillis(durationMs));
    }

    private Counter counter(String name, String... tags) {
        return Counter.builder(PREFIX + name)
                .tags(tags)
                .register(registry);
    }

    private Timer timer(String name, String... tags) {
        return Timer.builder(PREFIX + name)
                .tags(tags)
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
    }
}
