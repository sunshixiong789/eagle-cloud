package com.eagle.system.userrole.domain.event;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * 用户已创建事件
 * <p>
 * 当新用户注册成功时发布此事件
 *
 * @author eagle
 * @since 1.0.0
 */
@Getter
@AllArgsConstructor
public class UserCreatedEvent {

    /**
     * 用户ID
     */
    private @Nullable Long userId;

    /**
     * 用户名
     */
    private String username;

    /**
     * 手机号
     */
    private @Nullable String phone;

    /**
     * 邮箱
     */
    private @Nullable String email;

}
