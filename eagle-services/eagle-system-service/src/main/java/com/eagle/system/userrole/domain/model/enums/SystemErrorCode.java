package com.eagle.system.userrole.domain.model.enums;

import com.eagle.common.exception.ErrorCode;

/**
 * 系统管理资源错误码（20001–20020）
 */
public enum SystemErrorCode implements ErrorCode {

    DEPT_NOT_FOUND(20001, "error.dept.not_found", "部门不存在"),
    ROLE_NOT_FOUND(20002, "error.role.not_found", "角色不存在"),
    ROLE_SYSTEM_PROTECTED(20003, "error.role.system_protected", "系统内置角色受保护"),
    POST_NOT_FOUND(20005, "error.post.not_found", "岗位不存在"),
    ROLE_CODE_EXISTS(20007, "error.role.code_already_exists", "当前租户的角色编码已存在"),
    ROLE_IN_USE(20020, "error.role.in_use", "角色仍被成员引用"),
    POST_CODE_EXISTS(20008, "error.post.code_already_exists", "岗位编码已存在");

    private final ErrorCode.Meta meta;

    SystemErrorCode(int code, String messageKey, String defaultMessage) {
        this.meta = new ErrorCode.Meta(code, messageKey, defaultMessage);
    }

    @Override
    public ErrorCode.Meta meta() {
        return meta;
    }
}
