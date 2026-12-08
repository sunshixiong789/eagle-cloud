package com.eagle.common.tenant;

import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

import java.util.function.Supplier;

/**
 * 基于 {@link ThreadLocal} 与 SLF4J {@link MDC} 同步维护的当前线程租户上下文持有器。
 */
public final class TenantContextHolder {

    /**
     * 系统保留租户标识：根/平台作用域（禁止外部租户 ID 使用）。
     */
    public static final String ROOT_TENANT_ID = "__ROOT__";

    /**
     * 系统保留租户标识：未绑定态（禁止外部租户 ID 使用）。
     */
    public static final String UNBOUND_TENANT_ID = "__UNBOUND__";

    /**
     * SLF4J MDC 中的租户键名。
     */
    public static final String MDC_TENANT_ID = "tenantId";

    private static final ThreadLocal<@Nullable String> TENANT_ID = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> IGNORE_TENANT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private TenantContextHolder() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * 设置当前线程租户 ID，并同步更新 SLF4J MDC；传入 {@code null} 时清除租户 ID 及 MDC 键。
     *
     * @param tenantId 租户 ID，或 {@code null}
     */
    public static void setTenantId(@Nullable String tenantId) {
        if (tenantId == null) {
            TENANT_ID.remove();
            MDC.remove(MDC_TENANT_ID);
            return;
        }
        String validated = TenantIdValidator.validate(tenantId);
        TENANT_ID.set(validated);
        MDC.put(MDC_TENANT_ID, validated);
    }

    /**
     * 获取当前线程绑定的租户 ID；未绑定时返回 {@code null}。
     *
     * @return 当前租户 ID，或 {@code null}
     */
    public static @Nullable String getTenantId() {
        return TENANT_ID.get();
    }

    /**
     * 判断当前线程是否处于忽略租户隔离作用域。
     *
     * @return {@code true} 表示当前作用域显式忽略租户隔离
     */
    public static boolean isIgnoreTenant() {
        return Boolean.TRUE.equals(IGNORE_TENANT.get());
    }

    /**
     * 捕获当前线程租户上下文快照，用于跨线程传播或嵌套作用域恢复。
     *
     * @return 包含 {@code tenantId} 与 {@code ignoreTenant} 的快照
     */
    public static TenantContext capture() {
        return new TenantContext(getTenantId(), isIgnoreTenant());
    }

    /**
     * 将当前线程租户上下文及 MDC 恢复为指定快照；传入 {@code null} 时执行清空。
     *
     * @param context 待恢复的上下文快照，或 {@code null}
     */
    public static void restore(@Nullable TenantContext context) {
        if (context == null) {
            clear();
            return;
        }
        setTenantId(context.tenantId());
        setIgnoreTenant(context.ignoreTenant());
    }

    /**
     * 清空当前线程租户上下文与 MDC {@code tenantId} 键。
     */
    public static void clear() {
        TENANT_ID.remove();
        IGNORE_TENANT.remove();
        MDC.remove(MDC_TENANT_ID);
    }

    /**
     * 在指定租户上下文内执行无返回值任务，退出时自动恢复外层上下文快照。
     *
     * @param tenantId 目标租户 ID
     * @param action   待执行任务
     */
    public static void runAsTenant(String tenantId, Runnable action) {
        TenantContext previous = capture();
        try {
            setIgnoreTenant(false);
            setTenantId(tenantId);
            action.run();
        } finally {
            restore(previous);
        }
    }

    /**
     * 在指定租户上下文内执行有返回值任务，退出时自动恢复外层上下文快照。
     *
     * @param tenantId 目标租户 ID
     * @param action   待执行任务
     * @param <T>      返回值类型
     * @return 任务执行结果
     */
    public static <T> T runAsTenant(String tenantId, Supplier<T> action) {
        TenantContext previous = capture();
        try {
            setIgnoreTenant(false);
            setTenantId(tenantId);
            return action.get();
        } finally {
            restore(previous);
        }
    }

    /**
     * 在忽略租户隔离的作用域内执行无返回值任务，退出时自动恢复外层上下文快照。
     *
     * @param action 待执行任务
     */
    public static void runIgnoringTenant(Runnable action) {
        TenantContext previous = capture();
        try {
            setIgnoreTenant(true);
            action.run();
        } finally {
            restore(previous);
        }
    }

    /**
     * 在忽略租户隔离的作用域内执行有返回值任务，退出时自动恢复外层上下文快照。
     *
     * @param action 待执行任务
     * @param <T>    返回值类型
     * @return 任务执行结果
     */
    public static <T> T runIgnoringTenant(Supplier<T> action) {
        TenantContext previous = capture();
        try {
            setIgnoreTenant(true);
            return action.get();
        } finally {
            restore(previous);
        }
    }

    private static void setIgnoreTenant(boolean ignoreTenant) {
        if (ignoreTenant) {
            IGNORE_TENANT.set(Boolean.TRUE);
        } else {
            IGNORE_TENANT.remove();
        }
    }
}
