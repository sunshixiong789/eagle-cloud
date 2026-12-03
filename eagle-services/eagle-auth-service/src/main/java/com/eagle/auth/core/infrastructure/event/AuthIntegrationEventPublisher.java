package com.eagle.auth.core.infrastructure.event;

import com.eagle.amqp.publisher.DomainEventPublisher;
import com.eagle.auth.core.domain.event.AccountDeletedEvent;
import com.eagle.auth.core.domain.event.AccountEventIdentity;
import com.eagle.auth.core.domain.event.AccountPhoneChangedEvent;
import com.eagle.auth.core.domain.event.AccountRegisteredEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountDeletedIntegrationEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountPhoneChangedIntegrationEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountRegisteredIntegrationEvent;
import com.eagle.auth.core.infrastructure.remote.SystemUserSyncClient;
import com.eagle.common.event.BaseEvent;
import io.namastack.outbox.annotation.OutboxHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** 将持久化的账号事件投递到 RabbitMQ。注册和删除可由 HTTP 同步完成交付。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthIntegrationEventPublisher {

    public static final String TOPIC = "eagle_auth_events";

    private final DomainEventPublisher publisher;
    private final Optional<SystemUserSyncClient> systemUserSyncClient;

    @OutboxHandler(id = "auth.account.registered")
    public void onAccountRegistered(AccountRegisteredEvent event) {
        AccountRegisteredIntegrationEvent integration = new AccountRegisteredIntegrationEvent(
                event.accountId(), event.username(), event.phone(),
                event.nickname(), event.avatar(), event.email());
        restoreIdentity(integration, event.identity());
        try {
            publisher.publish(TOPIC, "account.registered", integration);
            log.debug("published account.registered, accountId={}", event.accountId());
        } catch (RuntimeException mqEx) {
            if (systemUserSyncClient.isEmpty()) {
                log.error("AMQP publish failed for account.registered, accountId={}", event.accountId(), mqEx);
                throw mqEx;
            }
            // 下游按账号 ID 幂等，可承接 broker 确认超时后的 HTTP 补投。
            log.warn("AMQP publish failed, falling back to HTTP sync, accountId={}",
                    event.accountId(), mqEx);
            try {
                systemUserSyncClient.get().syncFromAccount(integration);
                log.info("HTTP fallback sync succeeded, accountId={}", event.accountId());
            } catch (RuntimeException httpEx) {
                // 两条通道都失败 — 重新抛出异常使 Outbox 按退避策略重试。
                log.error("Both MQ and HTTP sync failed for accountId={} — retaining in outbox for retry",
                        event.accountId(), httpEx);
                throw httpEx;
            }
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
            if (systemUserSyncClient.isEmpty()) {
                log.error("AMQP publish failed for account.deleted, accountId={}", event.accountId(), mqEx);
                throw mqEx;
            }
            log.warn("AMQP publish failed, falling back to HTTP delete, accountId={}",
                    event.accountId(), mqEx);
            try {
                systemUserSyncClient.get().deleteByAccountId(event.accountId());
                log.info("HTTP fallback delete succeeded, accountId={}", event.accountId());
            } catch (RuntimeException httpEx) {
                log.error("Both MQ and HTTP delete failed for accountId={} — retaining in outbox for retry",
                        event.accountId(), httpEx);
                throw httpEx;
            }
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
