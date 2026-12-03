package com.eagle.system.userrole.application.event;

import com.eagle.common.event.BaseEvent;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * 账号删除集成事件(System 消费方消息契约)。
 * <p>
 * 与 auth-service 端 {@code com.eagle.auth.core.infrastructure.event.integration
 * .AccountDeletedIntegrationEvent} 字段对齐。
 * <p>
 * topic {@code eagle_auth_events},tag {@code account.deleted}。
 */
@Getter
@Setter
@NoArgsConstructor
public class AccountDeletedMessage extends BaseEvent {

    /** 事件协议版本(生产方 {@code AccountDeletedIntegrationEvent.EVENT_VERSION})。 */
    private @Nullable String eventVersion;
    private @Nullable Long accountId;
}
