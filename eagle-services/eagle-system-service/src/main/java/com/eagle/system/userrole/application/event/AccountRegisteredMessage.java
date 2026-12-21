package com.eagle.system.userrole.application.event;

import com.eagle.common.event.BaseEvent;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * 账号注册集成事件(System 消费方消息契约)。
 * <p>
 * 与 auth-service 端 {@code com.eagle.auth.core.infrastructure.event.integration
 * .AccountRegisteredIntegrationEvent} 字段对齐;两侧各自维护,新增字段保持向后兼容。
 * <p>
 * topic {@code eagle_auth_events} 或仅用于真实姓名建档的 {@code eagle_system_profiles},tag {@code account.registered}。
 */
@Getter
@Setter
@NoArgsConstructor
public class AccountRegisteredMessage extends BaseEvent {

    /** 事件协议版本(生产方 {@code AccountRegisteredIntegrationEvent.EVENT_VERSION})。 */
    private @Nullable String eventVersion;
    private @Nullable Long accountId;
    private @Nullable String username;
    private @Nullable String phone;
    private @Nullable String nickname;
    private @Nullable String avatar;
    private @Nullable String email;
    private @Nullable String name;
}
