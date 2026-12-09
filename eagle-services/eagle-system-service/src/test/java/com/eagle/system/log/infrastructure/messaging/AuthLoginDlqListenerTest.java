package com.eagle.system.log.infrastructure.messaging;

import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.common.alert.AlertEvent;
import com.eagle.common.alert.AlertService;
import com.eagle.common.alert.AlertSeverity;
import com.eagle.system.base.domain.port.DeadLetterStore;
import com.eagle.system.log.application.event.AuthLoginMessage;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("AuthLoginDlqListener")
class AuthLoginDlqListenerTest {

    @Mock
    private AlertService alertService;
    @Mock
    private DeadLetterStore deadLetterStore;

    private AuthLoginDlqListener listener;

    @BeforeEach
    void setUp() {
        listener = new AuthLoginDlqListener(
                new AmqpProperties(), alertService, deadLetterStore, new ObjectMapper());
    }

    @Test
    @DisplayName("handleDeadLetter 应落库并发送脱敏后的 WARN 告警")
    void persistsAndSendsMaskedAlert() {
        AuthLoginMessage event = new AuthLoginMessage();
        event.setAccountId(100L);
        event.setUsername("13800138000");

        listener.handleDeadLetter(event, 8);

        verify(deadLetterStore).save(eq(event.getEventId()), eq(AuthLoginConsumer.TOPIC),
                eq(AuthLoginConsumer.TAG), eq(AuthLoginConsumer.CONSUMER_GROUP), eq(8), any(), any());

        ArgumentCaptor<AlertEvent> captor = ArgumentCaptor.forClass(AlertEvent.class);
        verify(alertService).send(captor.capture());
        AlertEvent sent = captor.getValue();
        assertThat(sent.severity()).isEqualTo(AlertSeverity.WARN);
        assertThat(sent.contexts()).containsEntry("accountId", "100");
        assertThat(sent.contexts().get("username")).doesNotContain("13800138000");
    }

    @Test
    @DisplayName("死信落库失败时仍必须发送告警并保留原始异常")
    void shouldStillSendAlertWhenPersistFails() {
        AuthLoginMessage event = new AuthLoginMessage();
        event.setAccountId(100L);
        event.setUsername("alice");
        doThrow(new RuntimeException("db down"))
                .when(deadLetterStore).save(any(), any(), any(), any(), anyInt(), any(), any());

        assertThatThrownBy(() -> listener.handleDeadLetter(event, 8))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("db down");

        verify(alertService).send(any(AlertEvent.class));
    }

    @Test
    @DisplayName("事件携带 tenantId 时写入死信来源租户字段")
    void shouldForwardTenantIdToDeadLetterStoreWhenPresent() {
        AuthLoginMessage event = new AuthLoginMessage();
        event.setAccountId(100L);
        event.setUsername("alice");
        event.setTenantId("t_acme");

        listener.handleDeadLetter(event, 4);

        verify(deadLetterStore).save(eq(event.getEventId()), eq(AuthLoginConsumer.TOPIC),
                eq(AuthLoginConsumer.TAG), eq(AuthLoginConsumer.CONSUMER_GROUP), eq(4), any(), any(),
                eq("t_acme"));
    }
}
