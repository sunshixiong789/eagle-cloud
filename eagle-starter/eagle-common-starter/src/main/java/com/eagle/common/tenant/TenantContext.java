package com.eagle.common.tenant;

import org.jspecify.annotations.Nullable;

/**
 * 租户上下文不可变快照，用于跨线程传播及嵌套作用域保存/恢复。
 *
 * @param tenantId     当前线程绑定的租户 ID，未绑定时为 {@code null}
 * @param ignoreTenant 是否处于显式忽略租户隔离的作用域内
 */
public record TenantContext(@Nullable String tenantId, boolean ignoreTenant) {
}
