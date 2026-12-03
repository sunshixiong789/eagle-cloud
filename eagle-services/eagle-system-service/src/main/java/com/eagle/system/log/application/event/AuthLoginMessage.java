package com.eagle.system.log.application.event;

import com.eagle.common.event.BaseEvent;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * auth-service 登录日志集成事件(system-service 消费方本地契约)。
 */
@Getter
@Setter
@NoArgsConstructor
public class AuthLoginMessage extends BaseEvent {

    private @Nullable Long accountId;
    private @Nullable String username;
    private @Nullable String ip;
    private @Nullable String userAgent;
    private boolean success;
    private @Nullable String failReason;
}
