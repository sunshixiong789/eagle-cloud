package com.eagle.system.userrole.domain.event;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * 用户密码已修改事件
 * <p>
 * 当用户修改密码成功时发布此事件
 *
 * @author eagle
 * @since 1.0.0
 */
@Getter
@AllArgsConstructor
public class UserPasswordChangedEvent {

    /**
     * 用户ID
     */
    private @Nullable Long userId;

    /**
     * 用户名
     */
    private String username;
}
