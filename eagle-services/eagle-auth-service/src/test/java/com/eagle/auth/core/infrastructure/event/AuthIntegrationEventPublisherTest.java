package com.eagle.auth.core.infrastructure.event;

import com.eagle.auth.core.domain.event.AccountPhoneChangedEvent;
import com.eagle.auth.core.domain.event.AccountRegisteredEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountPhoneChangedIntegrationEvent;
import com.eagle.auth.core.infrastructure.event.integration.AccountRegisteredIntegrationEvent;
import com.eagle.auth.core.infrastructure.remote.SystemUserSyncClient;
import com.eagle.amqp.publisher.DomainEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;

import com.eagle.auth.core.domain.event.AccountDeletedEvent;
import com.eagle.amqp.exception.AmqpErrorCode;

import java.net.SocketTimeoutException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuthIntegrationEventPublisherTest {

    @Mock
    private DomainEventPublisher publisher;
    @Mock
    private SystemUserSyncClient systemUserSyncClient;
    private AuthIntegrationEventPublisher bridge;

    @BeforeEach
    void setUp() {
        bridge = new AuthIntegrationEventPublisher(publisher, Optional.of(systemUserSyncClient));
    }

    @Test
    void shouldPublishPhoneChangedWithCorrectTopicTagPayload() {
        bridge.onAccountPhoneChanged(new AccountPhoneChangedEvent(100L, "13900139000"));

        ArgumentCaptor<AccountPhoneChangedIntegrationEvent> captor =
                ArgumentCaptor.forClass(AccountPhoneChangedIntegrationEvent.class);
        verify(publisher).publish(
                org.mockito.ArgumentMatchers.eq("eagle_auth_events"),
                org.mockito.ArgumentMatchers.eq("account.phone-changed"),
                captor.capture());
        assertEquals(100L, captor.getValue().getAccountId());
        assertEquals("13900139000", captor.getValue().getPhone());
        assertEquals("1.0", captor.getValue().getEventVersion());
    }

    @Test
    @DisplayName("HTTP 写入结果因超时未知时保留重放，并沿用账号业务键")
    void shouldReplayRegistrationWithSameAccountIdWhenHttpTimesOut() {
        var event = new AccountRegisteredEvent(88L, "alice", null, null, null, null);
        var timeout = new ResourceAccessException("HTTP 读取响应超时", new SocketTimeoutException());
        doThrow(AmqpErrorCode.PUBLISH_FAILED.toServiceException())
                .when(publisher).publish(eq("eagle_auth_events"), eq("account.registered"), any());
        doThrow(timeout).doNothing().when(systemUserSyncClient).syncFromAccount(any());

        assertThatThrownBy(() -> bridge.onAccountRegistered(event)).isSameAs(timeout);
        bridge.onAccountRegistered(event);

        var requests = ArgumentCaptor.forClass(AccountRegisteredIntegrationEvent.class);
        verify(systemUserSyncClient, times(2)).syncFromAccount(requests.capture());
        assertThat(requests.getAllValues())
                .extracting(AccountRegisteredIntegrationEvent::getAccountId)
                .containsExactly(88L, 88L);
        assertThat(requests.getAllValues()).allSatisfy(message -> {
            assertThat(message.getEventId()).isEqualTo(event.identity().eventId());
            assertThat(message.getOccurredOn()).isEqualTo(event.identity().occurredOn());
        });
    }

    @Test
    void shouldDeserializeLegacyRegistrationWithoutCreatingNewIdentity() {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var old = json.readValue("{\"accountId\":88,\"username\":\"alice\"}", AccountRegisteredEvent.class);
        assertThat(old.identity()).isNull();
        assertThat(json.writeValueAsString(old)).doesNotContain("identity");
    }

    @Test
    void shouldFallBackToHttpWhenDeletePublishFails() {
        doThrow(AmqpErrorCode.PUBLISH_FAILED.toServiceException())
                .when(publisher).publish(eq("eagle_auth_events"), eq("account.deleted"), any());

        bridge.onAccountDeleted(new AccountDeletedEvent(88L));

        verify(systemUserSyncClient).deleteByAccountId(88L);
    }

    @Test
    void shouldRethrowWhenBothMqAndHttpFallbackFailForOutboxRetry() {
        doThrow(AmqpErrorCode.PUBLISH_FAILED.toServiceException())
                .when(publisher).publish(eq("eagle_auth_events"), eq("account.deleted"), any());
        doThrow(new RuntimeException("http down"))
                .when(systemUserSyncClient).deleteByAccountId(88L);

        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> bridge.onAccountDeleted(new AccountDeletedEvent(88L)));
    }
}
