package com.eagle.system.tenant.query;

import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 当前用户可选租户视图，供租户选择器与切换器展示。
 *
 * @param tenantId     租户业务编码
 * @param name         租户名称
 * @param owner        当前账号是否为该租户拥有者
 * @param lastActiveAt 最近一次在该租户下的活跃时间
 * @param current      是否为当前令牌绑定的租户
 */
public record TenantOptionView(
        String tenantId,
        String name,
        boolean owner,
        @Nullable LocalDateTime lastActiveAt,
        boolean current
) {
}
