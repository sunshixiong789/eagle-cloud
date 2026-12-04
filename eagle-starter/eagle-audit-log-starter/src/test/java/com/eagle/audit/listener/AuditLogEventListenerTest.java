package com.eagle.audit.listener;

import com.eagle.audit.event.AuditLogEvent;
import com.eagle.audit.handler.AuditLogHandler;
import com.eagle.audit.handler.LoggingAuditLogHandler;
import com.eagle.audit.model.AuditLogEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * {@link AuditLogEventListener} 与 {@link LoggingAuditLogHandler} 单元测试。
 */
@DisplayName("AuditLogEventListener 与 LoggingAuditLogHandler")
class AuditLogEventListenerTest {

    @Test
    @DisplayName("监听器委托 AuditLogHandler 处理，并在处理器抛异常时静默吞掉不影响主流程")
    void shouldDelegateAndSwallowHandlerExceptions() {
        AuditLogHandler handler = mock(AuditLogHandler.class);
        AuditLogEventListener listener = new AuditLogEventListener(handler);
        AuditLogEntry entry = AuditLogEntry.builder()
                .operatorId("1")
                .module("权限")
                .action("授权")
                .success(true)
                .costMs(12)
                .occurredAt(LocalDateTime.now())
                .build();

        listener.onAuditLogEvent(new AuditLogEvent(this, entry));
        verify(handler).handle(entry);

        doThrow(new RuntimeException("db error")).when(handler).handle(entry);
        assertThatCode(() -> listener.onAuditLogEvent(new AuditLogEvent(this, entry)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("LoggingAuditLogHandler 正常记录结构化审计日志")
    void loggingHandlerShouldExecuteWithoutError() {
        LoggingAuditLogHandler handler = new LoggingAuditLogHandler();
        AuditLogEntry entry = AuditLogEntry.builder()
                .operatorId("1")
                .module("系统")
                .action("登录")
                .success(true)
                .costMs(5)
                .clientIp("127.0.0.1")
                .build();

        assertThatCode(() -> handler.handle(entry)).doesNotThrowAnyException();
    }
}
