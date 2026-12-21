package com.eagle.auth.core.domain.model.valueobject;

import org.jspecify.annotations.Nullable;

/**
 * 用户画像提示（瞬态值对象）
 * <p>
 * 在 Account 工厂方法中设置，通过 {@code @PostPersist} 回调传递给
 * {@code AccountRegisteredEvent}，使 system 域能创建带正确 profile 的 User。
 * 事件发布后自动清除，不持久化到数据库。
 *
 * @param nickname 昵称（微信登录或管理员填写）
 * @param name 管理员录入的真实姓名，仅供 System 首次建档
 * @param avatar   头像 URL（微信登录时携带）
 * @param email    邮箱（管理员创建时填写）
 * @author sunshixiong
 */
public record ProfileHints(
        @Nullable String nickname,
        @Nullable String avatar,
        @Nullable String email,
        @Nullable String name
) {
    public ProfileHints(@Nullable String nickname, @Nullable String avatar, @Nullable String email) {
        this(nickname, avatar, email, null);
    }

    /**
     * 无资料提示。
     */
    public static final ProfileHints EMPTY = new ProfileHints(null, null, null);

    /**
     * 微信登录专用（仅携带昵称和头像）
     */
    public static ProfileHints ofWechat(@Nullable String nickname, @Nullable String avatar) {
        return new ProfileHints(nickname, avatar, null);
    }
}
