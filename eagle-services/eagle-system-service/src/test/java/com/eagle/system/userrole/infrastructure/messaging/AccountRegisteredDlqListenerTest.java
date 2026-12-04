package com.eagle.system.userrole.infrastructure.messaging;

import com.eagle.common.alert.AlertEvent;
import com.eagle.common.alert.AlertService;
import com.eagle.common.alert.AlertSeverity;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.system.userrole.domain.port.AccountDeadLetterPort;
import com.eagle.system.userrole.application.event.AccountRegisteredMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("AccountRegisteredDlqListener")
class AccountRegisteredDlqListenerTest {

    @Mock
    private AlertService alertService;
    @Mock
    private AccountDeadLetterPort deadLetters;

    private AccountRegisteredDlqListener listener;

    @BeforeEach
    void setUp() {
        listener = new AccountRegisteredDlqListener(
                new AmqpProperties(), alertService, deadLetters, new ObjectMapper());
    }

    @Test
    @DisplayName("originalTopic/originalConsumerGroup 应指向原 Consumer 的 topic/组")
    void originalConsumerGroupMatches() {
        assertThat(listener.getOriginalTopic()).isEqualTo(AccountRegisteredConsumer.TOPIC);
        assertThat(listener.getOriginalConsumerGroup())
                .isEqualTo(AccountRegisteredConsumer.CONSUMER_GROUP);
    }

    @Test
    @DisplayName("handleDeadLetter 应发出含 eventId/accountId/attempts 的 ERROR 告警")
    void sendsAlertWithFullContext() {
        AccountRegisteredMessage event = new AccountRegisteredMessage();
        event.setAccountId(100L);
        event.setUsername("alice");

        listener.handleDeadLetter(event, 16);

        ArgumentCaptor<AlertEvent> captor = ArgumentCaptor.forClass(AlertEvent.class);
        verify(alertService).send(captor.capture());
        AlertEvent sent = captor.getValue();

        assertThat(sent.severity()).isEqualTo(AlertSeverity.ERROR);
        assertThat(sent.category()).isEqualTo("mq-dlq");
        assertThat(sent.source()).isEqualTo("eagle-system-service");
        assertThat(sent.title()).contains("AccountRegistered");
        assertThat(sent.contexts())
                .containsEntry("accountId", "100")
                .containsEntry("username", "alice")
                .containsEntry("totalAttempts", "16")
                .containsKey("eventId");
    }

    @Test
    @DisplayName("handleDeadLetter 同时持久化 DeadLetterRecord(payload 含 accountId/username)")
    void persistsDeadLetterRecord() {
        AccountRegisteredMessage event = new AccountRegisteredMessage();
        event.setAccountId(100L);
        event.setUsername("alice");

        listener.handleDeadLetter(event, 16);

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(deadLetters).save(eq(event.getEventId()), eq("eagle_auth_events"), eq("account.registered"),
                eq("system_account_registered"), eq(16), payload.capture(), contains("traceId"));
        assertThat(payload.getValue())
                .contains("\"accountId\":100")
                .contains("\"username\":\"alice\"");
        assertThat(event.getEventId()).isNotBlank();
    }

    @Test
    @DisplayName("死信落库失败时仍必须发送告警并保留原始异常")
    void shouldStillSendAlertWhenPersistFails() {
        AccountRegisteredMessage event = new AccountRegisteredMessage();
        event.setAccountId(100L);
        event.setUsername("alice");
        doThrow(new RuntimeException("db down"))
                .when(deadLetters).save(any(), any(), any(), any(), anyInt(), any(), any());

        assertThatThrownBy(() -> listener.handleDeadLetter(event, 16))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("db down");

        verify(alertService).send(any(AlertEvent.class));
    }
}
