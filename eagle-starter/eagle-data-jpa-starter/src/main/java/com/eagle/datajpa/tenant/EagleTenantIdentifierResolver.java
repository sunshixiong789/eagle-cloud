package com.eagle.datajpa.tenant;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;

/**
 * 基于 {@link TenantContextHolder} 与 {@link TenantRuntime} 的 Hibernate 7 多租户标识解析器。
 *
 * <p>策略：
 * <ul>
 *   <li>多租户关闭时普通请求返回默认租户，显式管理事务使用 {@link JpaTenantScope} 的目标，保持单租户向后兼容；</li>
 *   <li>多租户开启且处于 {@code runIgnoringTenant} 作用域时返回 {@link TenantContextHolder#ROOT_TENANT_ID}，
 *       并通过 {@link #isRoot(String)} 解除 Hibernate 租户查询过滤；</li>
 *   <li>多租户开启且上下文存在有效租户 ID 时返回该租户 ID；</li>
 *   <li>多租户开启但上下文缺失时返回 {@link TenantContextHolder#UNBOUND_TENANT_ID}，实现读操作 Fail-Closed。</li>
 * </ul>
 */
public class EagleTenantIdentifierResolver implements CurrentTenantIdentifierResolver<String> {

    @Override
    public String resolveCurrentTenantIdentifier() {
        if (!TenantRuntime.isEnabled()) {
            return JpaTenantScope.singleTenantIdentifier();
        }
        if (TenantContextHolder.isIgnoreTenant()) {
            return TenantContextHolder.ROOT_TENANT_ID;
        }
        String current = TenantContextHolder.getTenantId();
        if (current != null && !current.isBlank()) {
            return current;
        }
        return TenantContextHolder.UNBOUND_TENANT_ID;
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return true;
    }

    @Override
    public boolean isRoot(String tenantId) {
        return TenantContextHolder.ROOT_TENANT_ID.equals(tenantId);
    }
}
