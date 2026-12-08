package com.eagle.system.tenant.domain.model.enums;

/**
 * 租户成员状态枚举。
 */
public enum TenantMemberStatus {

    /**
     * 正常可用。
     */
    ACTIVE,

    /**
     * 已禁用，禁止以该成员身份进入对应租户。
     */
    DISABLED
}
