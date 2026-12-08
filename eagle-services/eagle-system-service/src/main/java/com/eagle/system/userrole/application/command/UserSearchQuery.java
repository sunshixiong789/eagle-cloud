package com.eagle.system.userrole.application.command;

import org.jspecify.annotations.Nullable;

/**
 * 用户条件查询参数。
 *
 * @param username 用户名
 * @param email    邮箱
 * @param name     真实姓名
 */
public record UserSearchQuery(
        @Nullable String username,
        @Nullable String email,
        @Nullable String name
) {
}
