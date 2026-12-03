package com.eagle.common.pressuretest;

import org.jspecify.annotations.Nullable;

/**
 * 全链路灰度与压测流量上下文。
 *
 * <p>通过 ThreadLocal 持有当前请求的流量标签（来自请求头 {@code X-Eagle-Gray}）：
 * <ul>
 *   <li>{@code X-Eagle-Gray: true} — 兼容全链路压测流量（{@link #isPressureTest()} 为 {@code true}）</li>
 *   <li>{@code X-Eagle-Gray: canary}（或任意合法版本/泳道标签）— 路由到匹配 Consul {@code metadata.gray} 的灰度实例</li>
 * </ul>
 *
 * <p>由 {@link PressureTestFilter} 在入口写入并在 {@code finally} 块清理，
 * 由 {@code PropagatingHeadersClientHttpRequestInterceptor} 自动透传给下游服务，
 * 并由 {@code GrayRoutingServiceInstanceListSupplier} 在负载均衡层匹配对应灰度实例。
 *
 * @author eagle
 */
public final class PressureTestContext {

    /**
     * 灰度 / 压测流量请求头名称。
     */
    public static final String PRESSURE_TEST_HEADER = "X-Eagle-Gray";

    /**
     * 日志 MDC 灰度标签键。
     */
    public static final String MDC_GRAY_KEY = "gray";

    /**
     * 服务实例元数据灰度标签键（Consul {@code metadata.gray}）。
     */
    public static final String METADATA_GRAY_KEY = "gray";

    private static final ThreadLocal<@Nullable String> GRAY_TAG = new ThreadLocal<>();

    private PressureTestContext() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * 标记当前线程为压测流量（等价于设置灰度标签 {@code "true"}）。
     */
    public static void mark() {
        GRAY_TAG.set("true");
    }

    /**
     * 设置当前线程的灰度流量标签；传入 {@code null}、空白或 {@code "false"} 时清除标签。
     *
     * @param tag 灰度标签（如 {@code canary}、{@code v2}、{@code true}）
     */
    public static void setGrayTag(@Nullable String tag) {
        if (tag == null) {
            GRAY_TAG.remove();
            return;
        }
        String trimmed = tag.trim();
        if (trimmed.isEmpty() || "false".equalsIgnoreCase(trimmed)) {
            GRAY_TAG.remove();
            return;
        }
        GRAY_TAG.set(trimmed);
    }

    /**
     * 获取当前线程的灰度流量标签；未染色返回 {@code null}。
     *
     * @return 灰度标签，或 {@code null}
     */
    public static @Nullable String getGrayTag() {
        return GRAY_TAG.get();
    }

    /**
     * 判断当前线程是否携带任意灰度或压测标签。
     *
     * @return 存在有效标签返回 {@code true}
     */
    public static boolean isGray() {
        return GRAY_TAG.get() != null;
    }

    /**
     * 判断当前线程是否为压测流量（{@code X-Eagle-Gray: true}）。
     *
     * @return {@code true} 为压测流量，{@code false} 为正常或非压测流量
     */
    public static boolean isPressureTest() {
        return "true".equalsIgnoreCase(GRAY_TAG.get());
    }

    /**
     * 清除灰度 / 压测标记。
     *
     * <p><b>必须在请求结束时调用</b>，防止线程池复用导致的上下文泄漏。
     */
    public static void clear() {
        GRAY_TAG.remove();
    }
}
