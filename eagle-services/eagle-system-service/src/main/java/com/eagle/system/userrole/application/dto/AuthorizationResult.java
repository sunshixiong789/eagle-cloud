package com.eagle.system.userrole.application.dto;

import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 账号授权查询视图（由应用层组合用户资料与启用角色标识）。
 *
 * @param name      用户真实姓名
 * @param avatar    头像 URL
 * @param roleCodes 启用角色业务标识集合
 */
public record AuthorizationResult(
        @Nullable String name,
        @Nullable String avatar,
        Set<String> roleCodes
) {
}
