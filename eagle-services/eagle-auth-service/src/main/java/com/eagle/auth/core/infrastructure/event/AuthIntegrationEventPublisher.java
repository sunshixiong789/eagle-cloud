package com.eagle.auth.core.infrastructure.event;

import com.eagle.amqp.publisher.DomainEventPublisher;
import com.eagle.auth.core.domain.event.AccountDeletedEvent;
import com.eagle.auth.core.domain.event.AccountEventIdentity;
import com.eagle.auth.core.domain.event.AccountPhoneChangedEvent;
import com.eagle.auth.core.domain.event.AccountRegisteredEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountDeletedIntegrationEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountPhoneChangedIntegrationEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountRegisteredIntegrationEvent;
import com.eagle.common.event.BaseEvent;
import io.namastack.outbox.annotation.OutboxHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 将持久化的账号集成事件可靠投递到 RabbitMQ，失败由 Outbox 按退避策略自动重试。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthIntegrationEventPublisher {

    public static final String TOPIC = "eagle_auth_events";

    private final DomainEventPublisher publisher;

    // 同步监听时沿用 HTTP 请求 MDC。该日志只建立关联，投递结果另以 Outbox 为准。
    @org.springframework.context.event.EventListener
    public void correlateRegistration(AccountRegisteredEvent event) {
        if (event.identity() != null) {
            log.info("注册请求关联事件 eventId={}", event.identity().eventId());
        }
    }

    @org.springframework.context.event.EventListener
    public void correlateDeletion(AccountDeletedEvent event) {
        if (event.identity() != null) {
            log.info("注销请求关联事件 eventId={}", event.identity().eventId());
        }
    }

    @OutboxHandler(id = "auth.account.registered")
    public void onAccountRegistered(AccountRegisteredEvent event) {
        AccountRegisteredIntegrationEvent integration = new AccountRegisteredIntegrationEvent(
                event.accountId(), event.username(), event.phone(),
                event.nickname(), event.avatar(), event.email(), event.name());
        restoreIdentity(integration, event.identity());
        try {
            // 建档信息只投递一次，独立 exchange 避免通配订阅收到真实姓名。
            publisher.publish(event.name() == null ? TOPIC : "eagle_system_profiles", "account.registered", integration);
            log.debug("published account.registered, accountId={}", event.accountId());
        } catch (RuntimeException mqEx) {
            log.error("AMQP publish failed for account.registered, accountId={} — retaining in outbox for retry",
                    event.accountId(), mqEx);
            throw mqEx;
        }
    }

    @OutboxHandler(id = "auth.account.deleted")
    public void onAccountDeleted(AccountDeletedEvent event) {
        var integration = new AccountDeletedIntegrationEvent(event.accountId());
        restoreIdentity(integration, event.identity());
        try {
            publisher.publish(TOPIC, "account.deleted", integration);
            log.debug("published account.deleted, accountId={}", event.accountId());
        } catch (RuntimeException mqEx) {
            log.error("AMQP publish failed for account.deleted, accountId={} — retaining in outbox for retry",
                    event.accountId(), mqEx);
            throw mqEx;
        }
    }

    @OutboxHandler(id = "auth.account.phone-changed")
    public void onAccountPhoneChanged(AccountPhoneChangedEvent event) {
        var integration = new AccountPhoneChangedIntegrationEvent(event.accountId(), event.phone());
        restoreIdentity(integration, event.identity());
        try {
            publisher.publish(TOPIC, "account.phone-changed", integration);
            log.debug("published account.phone-changed, accountId={}", event.accountId());
        } catch (RuntimeException mqEx) {
            log.error("AMQP publish failed for account.phone-changed, accountId={} — "
                    + "retaining in outbox for retry", event.accountId(), mqEx);
            throw mqEx;
        }
    }

    private static void restoreIdentity(BaseEvent integration, @Nullable AccountEventIdentity identity) {
        // 旧发布表中的消息尚无 identity，保留它们原有的投递语义。
        if (identity != null) {
            integration.setEventId(identity.eventId());
            integration.setOccurredOn(identity.occurredOn());
        }
    }
}
