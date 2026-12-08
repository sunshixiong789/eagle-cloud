package com.eagle.system.tenant.domain.model.enums;

/**
 * 租户生命周期状态枚举。
 */
public enum TenantStatus {

    /**
     * 正常可用。
     */
    ACTIVE,

    /**
     * 已停用，禁止业务访问与登录。
     */
    SUSPENDED,

    /**
     * 已删除（终态，不可恢复或修改）。
     */
    DELETED
}
