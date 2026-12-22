package com.eagle.auth.core.infrastructure.event;

import com.eagle.amqp.exception.AmqpErrorCode;
import com.eagle.amqp.publisher.DomainEventPublisher;
import com.eagle.amqp.publisher.RequiresSubscriber;
import com.eagle.auth.core.domain.event.AccountDeletedEvent;
import com.eagle.auth.core.domain.event.AccountPhoneChangedEvent;
import com.eagle.auth.core.domain.event.AccountRegisteredEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountDeletedIntegrationEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountPhoneChangedIntegrationEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountRegisteredIntegrationEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuthIntegrationEventPublisherTest {

    @Mock
    private DomainEventPublisher publisher;
    private AuthIntegrationEventPublisher bridge;

    @Test
    @DisplayName("带真实姓名的建档只写入专用交换机，公共订阅不收副本")
    void shouldPublishOnlyToProfileExchangeWhenNameIsPresent() {
        bridge.onAccountRegistered(new AccountRegisteredEvent(42L, "abc", null, null, null, null, "样例"));
        var captor = ArgumentCaptor.forClass(AccountRegisteredIntegrationEvent.class);
        verify(publisher).publish(eq("eagle_system_profiles"), eq("account.registered"), captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("样例");
        org.mockito.Mockito.verifyNoMoreInteractions(publisher);
    }

    @BeforeEach
    void setUp() {
        bridge = new AuthIntegrationEventPublisher(publisher);
    }

    @Test
    void shouldPublishRegisteredWithIdentityPreserved() {
        var event = new AccountRegisteredEvent(88L, "alice", "13900139000", "Alice", null, null);

        bridge.onAccountRegistered(event);

        var captor = ArgumentCaptor.forClass(AccountRegisteredIntegrationEvent.class);
        verify(publisher).publish(eq("eagle_auth_events"), eq("account.registered"), captor.capture());
        assertThat(captor.getValue()).isInstanceOf(RequiresSubscriber.class);
        assertThat(captor.getValue().getAccountId()).isEqualTo(88L);
        assertThat(captor.getValue().getEventId()).isEqualTo(event.identity().eventId());
        assertThat(captor.getValue().getOccurredOn()).isEqualTo(event.identity().occurredOn());
    }

    @Test
    void shouldPublishDeletedWithIdentityPreserved() {
        var event = new AccountDeletedEvent(88L);

        bridge.onAccountDeleted(event);

        var captor = ArgumentCaptor.forClass(AccountDeletedIntegrationEvent.class);
        verify(publisher).publish(eq("eagle_auth_events"), eq("account.deleted"), captor.capture());
        assertThat(captor.getValue()).isInstanceOf(RequiresSubscriber.class);
        assertThat(captor.getValue().getAccountId()).isEqualTo(88L);
        assertThat(captor.getValue().getEventId()).isEqualTo(event.identity().eventId());
        assertThat(captor.getValue().getOccurredOn()).isEqualTo(event.identity().occurredOn());
    }

    @Test
    void shouldPublishPhoneChangedWithCorrectTopicTagPayload() {
        bridge.onAccountPhoneChanged(new AccountPhoneChangedEvent(100L, "13900139000"));

        var captor = ArgumentCaptor.forClass(AccountPhoneChangedIntegrationEvent.class);
        verify(publisher).publish(eq("eagle_auth_events"), eq("account.phone-changed"), captor.capture());
        assertEquals(100L, captor.getValue().getAccountId());
        assertEquals("13900139000", captor.getValue().getPhone());
        assertEquals("1.0", captor.getValue().getEventVersion());
    }

    @Test
    @DisplayName("AMQP 发布失败时直接重抛异常交由 Outbox 退避重试，不再点对点 HTTP 兜底")
    void shouldRethrowWhenMqPublishFailsForOutboxRetry() {
        var failure = AmqpErrorCode.PUBLISH_FAILED.toServiceException();
        doThrow(failure).when(publisher).publish(eq("eagle_auth_events"), eq("account.registered"), any());
        doThrow(failure).when(publisher).publish(eq("eagle_auth_events"), eq("account.deleted"), any());

        assertThatThrownBy(() -> bridge.onAccountRegistered(
                new AccountRegisteredEvent(88L, "alice", null, null, null, null)))
                .isSameAs(failure);
        assertThatThrownBy(() -> bridge.onAccountDeleted(new AccountDeletedEvent(88L)))
                .isSameAs(failure);
    }

    @Test
    @DisplayName("旧注册事件回放只投递通用通道且不附加姓名")
    void shouldDeserializeLegacyRegistrationWithoutCreatingNewIdentity() {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var old = json.readValue("{\"accountId\":88,\"username\":\"alice\"}", AccountRegisteredEvent.class);
        assertThat(old.identity()).isNull();
        bridge.onAccountRegistered(old);
        var payload = ArgumentCaptor.forClass(AccountRegisteredIntegrationEvent.class);
        verify(publisher).publish(eq("eagle_auth_events"), eq("account.registered"), payload.capture());
        assertThat(payload.getValue().getName()).isNull();
        org.mockito.Mockito.verifyNoMoreInteractions(publisher);
        assertThat(json.writeValueAsString(old)).doesNotContain("identity");
    }
}
