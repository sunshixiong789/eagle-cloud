package com.eagle.system.log.domain.model.enums;

import com.eagle.common.exception.ErrorCode;

/**
 * 日志错误码
 */
public enum LogErrorCode implements ErrorCode {

    LOG_NOT_FOUND(20006, "error.log.not_found", "日志不存在");

    private final ErrorCode.Meta meta;

    LogErrorCode(int code, String messageKey, String defaultMessage) {
        this.meta = new ErrorCode.Meta(code, messageKey, defaultMessage);
    }

    @Override
    public ErrorCode.Meta meta() {
        return meta;
    }
}
