package com.eagle.system.message.infrastructure.messaging;

import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.common.alert.AlertEvent;
import com.eagle.common.alert.AlertService;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.system.message.application.event.SendUserMessageMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("SendUserMessageDlqListener")
class SendUserMessageDlqListenerTest {

    @AfterEach
    void cleanup() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("eventId 为空或超长时应规范化落库，并优先使用租户上下文标识")
    void shouldNormalizeEventIdAndPreferTenantContext() {
        AlertService alertService = mock(AlertService.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var listener = new SendUserMessageDlqListener(new AmqpProperties(), alertService, jdbc);

        var blankEvent = new SendUserMessageMessage();
        blankEvent.setEventId(null);
        blankEvent.setTenantId(null);

        TenantContextHolder.runAsTenant("t-alpha", () -> listener.handleDeadLetter(blankEvent, 3));

        var eventIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(anyString(), eventIdCaptor.capture(), eq("t-alpha"), eq(3));
        assertThat(eventIdCaptor.getValue()).startsWith("missing-").hasSizeLessThanOrEqualTo(64);
        verify(alertService).send(any(AlertEvent.class));
    }

    @Test
    @DisplayName("死信落库失败时仍须发送告警，再重抛持久层异常")
    void shouldStillAlertWhenPersistenceFails() {
        AlertService alertService = mock(AlertService.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), anyInt()))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        var listener = new SendUserMessageDlqListener(new AmqpProperties(), alertService, jdbc);

        var event = new SendUserMessageMessage();
        event.setEventId("e".repeat(100));

        assertThatThrownBy(() -> listener.handleDeadLetter(event, 4))
                .isInstanceOf(DataAccessResourceFailureException.class);
        var alertCaptor = ArgumentCaptor.forClass(AlertEvent.class);
        verify(alertService).send(alertCaptor.capture());
        assertThat(alertCaptor.getValue().contexts().get("eventId")).hasSize(64);
    }
}
