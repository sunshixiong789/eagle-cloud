package com.eagle.datajpa.base;

import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.datajpa.tenant.JpaTenantScope;
import org.jspecify.annotations.Nullable;

/**
 * 多租户实体持久化前租户标识守卫（包内共享，避免多个 {@code @MappedSuperclass} 基类重复实现）。
 */
final class TenantEntityGuard {

    private TenantEntityGuard() {
        throw new IllegalStateException("Utility class");
    }

    static String resolveOrValidateTenantId(@Nullable String currentTenantId) {
        if (TenantRuntime.isEnabled()) {
            String contextTenantId = TenantContextHolder.getTenantId();
            if (TenantContextHolder.isIgnoreTenant()
                    || contextTenantId == null
                    || contextTenantId.isBlank()) {
                throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
            }
            if (currentTenantId != null
                    && (currentTenantId.isBlank()
                    || TenantContextHolder.UNBOUND_TENANT_ID.equals(currentTenantId)
                    || TenantContextHolder.ROOT_TENANT_ID.equals(currentTenantId))) {
                throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
            }
            return currentTenantId != null ? currentTenantId : contextTenantId;
        }
        return currentTenantId != null ? currentTenantId : JpaTenantScope.singleTenantIdentifier();
    }
}
