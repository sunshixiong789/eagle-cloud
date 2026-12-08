package com.eagle.common.tenant;

import com.eagle.common.exception.ErrorCode;

/**
 * 多租户上下文错误码（17001–17003）。
 */
public enum TenantContextErrorCode implements ErrorCode {

    TENANT_ID_INVALID(17001, "error.tenant.id_invalid", "租户 ID 格式非法"),
    TENANT_HEADER_MISMATCH(17002, "error.tenant.header_mismatch", "租户请求头与当前上下文不匹配"),
    TENANT_CONTEXT_MISSING(17003, "error.tenant.context_missing", "缺少租户上下文");

    private final ErrorCode.Meta meta;

    TenantContextErrorCode(int code, String messageKey, String defaultMessage) {
        this.meta = new ErrorCode.Meta(code, messageKey, defaultMessage);
    }

    @Override
    public ErrorCode.Meta meta() {
        return meta;
    }
}
