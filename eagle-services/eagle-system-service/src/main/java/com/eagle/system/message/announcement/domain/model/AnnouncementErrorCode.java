package com.eagle.system.message.announcement.domain.model;

import com.eagle.common.exception.ErrorCode;

/**
 * 公告模块错误码（30551-30599）。
 *
 * @author sunshixiong
 */
public enum AnnouncementErrorCode implements ErrorCode {

    ANNOUNCEMENT_NOT_FOUND(30551, "announcement.not_found", "公告不存在"),
    ANNOUNCEMENT_INVALID(30552, "announcement.invalid", "公告参数非法"),
    ANNOUNCEMENT_REVOKED(30553, "announcement.revoked", "公告已撤回"),
    ROLE_REQUIRED(30554, "announcement.role_required", "定向公告须提供非空的角色标识"),
    TAG_UNAVAILABLE(30555, "announcement.tag_unavailable", "暂不支持标签定向公告");

    private final ErrorCode.Meta meta;

    AnnouncementErrorCode(int code, String messageKey, String defaultMessage) {
        this.meta = new ErrorCode.Meta(code, messageKey, defaultMessage);
    }

    @Override
    public ErrorCode.Meta meta() {
        return meta;
    }
}
