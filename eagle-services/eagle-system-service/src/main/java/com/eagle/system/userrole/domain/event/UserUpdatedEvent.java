package com.eagle.system.userrole.domain.event;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * 用户信息变更事件
 * <p>
 * 用户资料、联系方式或角色变更后发布，供本域监听器记录用户变更。
 *
 * @author sunshixiong
 */
@Getter
@AllArgsConstructor
public class UserUpdatedEvent {

    /**
     * 用户 ID
     */
    private @Nullable Long userId;

    /**
     * 用户名
     */
    private String username;
}
