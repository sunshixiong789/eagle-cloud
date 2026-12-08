package com.eagle.common.tenant;

import org.jspecify.annotations.Nullable;

import java.util.regex.Pattern;

/**
 * 租户 ID 格式与保留字校验器。
 */
public final class TenantIdValidator {

    private static final Pattern TENANT_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    private TenantIdValidator() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * 校验非空租户 ID，非法或命中保留字时抛出 {@link com.eagle.common.exception.DomainException}。
     *
     * @param tenantId 待校验的租户 ID
     * @return 校验通过的租户 ID
     */
    public static String validate(String tenantId) {
        if (!isValid(tenantId)) {
            throw TenantContextErrorCode.TENANT_ID_INVALID.toDomainException();
        }
        return tenantId;
    }

    /**
     * 校验可空租户 ID；传入 {@code null} 时原样返回 {@code null}，否则执行严格格式校验。
     *
     * @param tenantId 待校验的租户 ID（可为 {@code null}）
     * @return 校验通过的租户 ID 或 {@code null}
     */
    public static @Nullable String validateNullable(@Nullable String tenantId) {
        if (tenantId == null) {
            return null;
        }
        return validate(tenantId);
    }

    /**
     * 判断租户 ID 是否符合安全格式且未占用系统保留字。
     *
     * @param tenantId 待检查的租户 ID
     * @return 合法返回 {@code true}
     */
    public static boolean isValid(@Nullable String tenantId) {
        if (tenantId == null || tenantId.isEmpty()) {
            return false;
        }
        if (TenantContextHolder.ROOT_TENANT_ID.equals(tenantId)
                || TenantContextHolder.UNBOUND_TENANT_ID.equals(tenantId)) {
            return false;
        }
        return TENANT_ID_PATTERN.matcher(tenantId).matches();
    }
}
