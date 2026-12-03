package com.eagle.auth.core.infrastructure.event;

import com.eagle.common.event.BaseEvent;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 登录日志集成事件。
 *
 * <p>tag {@code auth.login}，topic {@code eagle_auth_events}。
 */
@Getter
@NoArgsConstructor
public class LoginLogIntegrationEvent extends BaseEvent {

    private @Nullable Long accountId;
    private @Nullable String username;
    private @Nullable String ip;
    private @Nullable String userAgent;
    private boolean success;
    private @Nullable String failReason;

    public LoginLogIntegrationEvent(@Nullable Long accountId, @Nullable String username,
                                    @Nullable String ip, @Nullable String userAgent,
                                    boolean success, @Nullable String failReason) {
        this.accountId = accountId;
        this.username = username;
        this.ip = ip;
        this.userAgent = userAgent;
        this.success = success;
        this.failReason = failReason;
    }
}
