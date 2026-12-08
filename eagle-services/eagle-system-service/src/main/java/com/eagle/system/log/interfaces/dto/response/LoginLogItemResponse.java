package com.eagle.system.log.interfaces.dto.response;

import com.eagle.system.log.application.dto.LoginLogItemView;
import org.jspecify.annotations.Nullable;

/**
 * 登录日志列表项响应（前端友好字段）
 *
 * @param ip         登录 IP（来自 remoteAddr）
 * @param browser    浏览器（解析自 userAgent）
 * @param os         操作系统（解析自 userAgent）
 * @param status     状态：SUCCESS 或 FAIL（FAILURE 映射为 FAIL）
 * @param loginTime  登录时间（来自 createTime）
 * @param failReason 失败原因（来自 exception 字段）
 */
public record LoginLogItemResponse(
        Long id,
        @Nullable Long userId,
        @Nullable String username,
        @Nullable String ip,
        String browser,
        String os,
        String status,
        @Nullable String loginTime,
        @Nullable String failReason
) {
    /** 从应用层登录日志明细视图构造响应。 */
    public static LoginLogItemResponse of(LoginLogItemView view) {
        return new LoginLogItemResponse(
                view.id(),
                view.userId(),
                view.username(),
                view.ip(),
                view.browser(),
                view.os(),
                view.status(),
                view.loginTime(),
                view.failReason()
        );
    }
}
