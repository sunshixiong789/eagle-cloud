package com.eagle.idempotency.support;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;

/**
 * 幂等 Redis Key 构造器，统一拼接多租户隔离前缀。
 */
public final class IdempotencyKeyBuilder {

    private IdempotencyKeyBuilder() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * 按当前租户上下文构造完整 Redis Key。
     *
     * @param keyPrefix 幂等 Key 前缀
     * @param segment   分段标识（{@code token} / {@code result} / {@code biz}）
     * @param value     Token 或业务键
     * @return 完整 Redis Key
     */
    public static String buildKey(String keyPrefix, String segment, String value) {
        if (!TenantRuntime.isEnabled() || TenantContextHolder.isIgnoreTenant()) {
            return keyPrefix + segment + ":" + value;
        }
        String tenantId = TenantContextHolder.getTenantId();
        String effectiveTenant = (tenantId != null && !tenantId.isBlank())
                ? tenantId
                : TenantContextHolder.UNBOUND_TENANT_ID;
        return keyPrefix + "t:" + effectiveTenant + ":" + segment + ":" + value;
    }
}
