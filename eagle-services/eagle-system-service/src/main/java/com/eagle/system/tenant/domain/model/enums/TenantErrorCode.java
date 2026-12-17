package com.eagle.system.tenant.domain.model.enums;

import com.eagle.common.exception.ErrorCode;

/**
 * 租户管理模块错误码（41001–41015）。
 */
public enum TenantErrorCode implements ErrorCode {

    TENANT_NOT_FOUND(41001, "error.tenant.not_found", "租户不存在"),
    TENANT_ALREADY_EXISTS(41002, "error.tenant.already_exists", "租户已存在"),
    TENANT_DOMAIN_EXISTS(41003, "error.tenant.domain_exists", "租户域名已存在"),
    TENANT_SUSPENDED(41004, "error.tenant.suspended", "租户已停用"),
    TENANT_EXPIRED(41005, "error.tenant.expired", "租户已过期"),
    DEFAULT_TENANT_PROTECTED(41006, "error.tenant.default_protected", "默认租户受保护，不允许该操作"),
    TENANT_MEMBER_NOT_FOUND(41007, "error.tenant.member_not_found", "租户成员不存在"),
    TENANT_MEMBER_ALREADY_EXISTS(41008, "error.tenant.member_already_exists", "该账号已是租户成员"),
    TENANT_MEMBER_DISABLED(41009, "error.tenant.member_disabled", "租户成员已被禁用"),
    TENANT_LAST_OWNER_PROTECTED(41010, "error.tenant.last_owner_protected", "租户至少保留一名活跃所有者"),
    TENANT_MEMBER_LIMIT_EXCEEDED(41011, "error.tenant.member_limit_exceeded", "超出租户配额或角色数量限制"),
    TENANT_ACCESS_DENIED(41012, "error.tenant.access_denied", "无权访问该租户"),
    TENANT_ROLE_SCOPE_MISMATCH(41013, "error.tenant.role_scope_mismatch", "所分配角色不属于当前租户"),
    TENANT_CLOSURE_DENIED(41014, "error.tenant.closure_denied", "不符合租户注销或恢复条件"),
    INVITATION_UNAVAILABLE(41015, "error.tenant.invitation_unavailable", "邀请已失效或不可用");

    private final ErrorCode.Meta meta;

    TenantErrorCode(int code, String messageKey, String defaultMessage) {
        this.meta = new ErrorCode.Meta(code, messageKey, defaultMessage);
    }

    @Override
    public ErrorCode.Meta meta() {
        return meta;
    }
}
