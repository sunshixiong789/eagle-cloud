package com.eagle.auth.core.domain.event;

import com.github.f4b6a3.uuid.UuidCreator;

import java.time.LocalDateTime;

/** 在业务事务中确定消息身份，重投沿用同一事件 ID 和发生时间。 */
public record AccountEventIdentity(String eventId, LocalDateTime occurredOn) {

    static final String OUTBOX_TARGET = "eagle_auth_events::#{'account-' + #this.accountId()}";

    static AccountEventIdentity create() {
        return new AccountEventIdentity(UuidCreator.getTimeOrderedEpoch().toString(), LocalDateTime.now());
    }
}
