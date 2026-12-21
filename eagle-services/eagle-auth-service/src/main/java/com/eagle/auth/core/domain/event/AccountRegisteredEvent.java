package com.eagle.auth.core.domain.event;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.events.Externalized;

/**
 * 账号注册事件（跨域集成事件）
 * <p>
 * auth 域创建 Account 后发布此事件，system 域订阅后创建对应的 User。
 * 事件类放在 auth 域的 domain/event 包中，通过 Named Interface "event" 暴露给其他模块。
 *
 * @author sunshixiong
 */
@Externalized(AccountEventIdentity.OUTBOX_TARGET)
public record AccountRegisteredEvent(
        // 账号 ID
        Long accountId,

        // 用户名（system 域冗余存储，用于显示和搜索）
        String username,

        // 手机号（可选）
        @Nullable String phone,

        // 昵称（微信登录时可能有值）
        @Nullable String nickname,

        // 头像 URL（微信登录时可能有值）
        @Nullable String avatar,

        // 邮箱（可选，传入时写入 User）
        @Nullable String email,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String name,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable AccountEventIdentity identity
) {
    public AccountRegisteredEvent(Long accountId, String username, @Nullable String phone, @Nullable String nickname,
                                  @Nullable String avatar, @Nullable String email) {
        this(accountId, username, phone, nickname, avatar, email, null);
    }

    public AccountRegisteredEvent(Long accountId, String username, @Nullable String phone, @Nullable String nickname,
                                  @Nullable String avatar, @Nullable String email, @Nullable String name) {
        this(accountId, username, phone, nickname, avatar, email, name, AccountEventIdentity.create());
    }
}
