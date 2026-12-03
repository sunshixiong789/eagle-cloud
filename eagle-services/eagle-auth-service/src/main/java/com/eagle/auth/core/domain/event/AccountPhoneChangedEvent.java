package com.eagle.auth.core.domain.event;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.events.Externalized;

/**
 * 手机号变更事件（跨域集成事件）。
 *
 * <p>auth 域替换 Account 手机号后发布，由 {@code AuthIntegrationEventPublisher} 转成
 * 集成事件发往 RabbitMQ。事件类放在 domain/event 包，通过 Named Interface "event" 暴露。
 *
 * @author sunshixiong
 */
@Externalized(AccountEventIdentity.OUTBOX_TARGET)
public record AccountPhoneChangedEvent(
        // 账号 ID
        Long accountId,

        // 变更后的新手机号
        String phone,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable AccountEventIdentity identity
) {
    public AccountPhoneChangedEvent(Long accountId, String phone) {
        this(accountId, phone, AccountEventIdentity.create());
    }
}
