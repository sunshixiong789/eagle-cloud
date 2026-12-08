package com.eagle.common.tenant;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * 多租户全局运行时配置视图。
 *
 * <p>供无 Spring 注入能力的静态位置（如 {@link com.eagle.common.event.BaseEvent} 构造器、
 * 过滤器或缓存键解析器）读取生效中的 {@link TenantProperties}。
 */
public final class TenantRuntime {

    private static volatile TenantProperties properties = new TenantProperties();

    private TenantRuntime() {
        throw new IllegalStateException("Utility class");
    }

    static void configure(TenantProperties tenantProperties) {
        properties = Objects.requireNonNull(tenantProperties, "tenantProperties must not be null");
    }

    /**
     * 供单元测试显式注入多租户运行时配置。
     *
     * @param tenantProperties 测试配置对象
     */
    public static void configureForTest(TenantProperties tenantProperties) {
        configure(tenantProperties);
    }

    /**
     * 重置为默认 {@link TenantProperties}（单元测试 {@code @AfterEach} 清理使用）。
     */
    public static void reset() {
        properties = new TenantProperties();
    }

    /**
     * 判断多租户特性是否启用。
     *
     * @return 启用返回 {@code true}
     */
    public static boolean isEnabled() {
        return properties.isEnabled();
    }

    /**
     * 获取默认租户 ID。
     *
     * @return 默认租户 ID
     */
    public static String getDefaultTenantId() {
        return properties.getDefaultTenantId();
    }

    /**
     * 获取租户请求头名称。
     *
     * @return 请求头名称
     */
    public static String getHeaderName() {
        return properties.getHeaderName();
    }

    /**
     * 判断是否允许超级管理员通过请求头切换租户。
     *
     * @return 允许返回 {@code true}
     */
    public static boolean isAllowHeaderOverrideForSuperAdmin() {
        return properties.isAllowHeaderOverrideForSuperAdmin();
    }

    /**
     * 判断指定缓存名称是否属于全局共享缓存（不按租户维度隔离）。
     *
     * @param cacheName 缓存名称
     * @return 属于全局缓存返回 {@code true}
     */
    public static boolean isGlobalCache(@Nullable String cacheName) {
        return cacheName != null && properties.getGlobalCacheNames().contains(cacheName);
    }
}
