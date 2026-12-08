package com.eagle.system.userrole.application.command;

import org.jspecify.annotations.Nullable;

/**
 * 更新用户档案命令。
 *
 * @param name     真实姓名
 * @param nickname 昵称
 * @param avatar   头像 URL
 * @param email    邮箱
 */
public record UpdateUserCommand(
        @Nullable String name,
        @Nullable String nickname,
        @Nullable String avatar,
        @Nullable String email
) {
}
