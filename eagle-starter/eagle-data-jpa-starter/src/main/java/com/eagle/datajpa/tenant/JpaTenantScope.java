package com.eagle.datajpa.tenant;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;

import java.util.function.Supplier;

/**
 * 平台管理操作在开启独立事务前显式选择持久化租户，支持提前准备尚未开启隔离的业务租户。
 */
public final class JpaTenantScope {

    private static final ScopedValue<String> TARGET = ScopedValue.newInstance();

    private JpaTenantScope() {
    }

    /**
     * 在指定租户中执行同步任务。调用方在任务内开启新事务，退出时恢复原作用域。
     */
    public static <T> T call(String tenantId, Supplier<T> action) {
        String validId = TenantIdValidator.validate(tenantId);
        return TenantContextHolder.runAsTenant(validId, () -> ScopedValue.where(TARGET, validId).call(action::get));
    }

    /**
     * 单租户模式下普通请求使用默认租户，仅显式管理操作使用目标租户。
     */
    public static String singleTenantIdentifier() {
        return TARGET.orElse(TenantRuntime.getDefaultTenantId());
    }
}
