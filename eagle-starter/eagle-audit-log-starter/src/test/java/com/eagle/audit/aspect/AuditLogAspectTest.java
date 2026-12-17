package com.eagle.audit.aspect;

import com.eagle.audit.annotation.AuditLog;
import com.eagle.audit.context.AuditLogUserProvider;
import com.eagle.audit.event.AuditLogEvent;
import com.eagle.audit.model.AuditLogEntry;
import com.eagle.audit.properties.AuditLogProperties;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AuditLogAspect} 单元测试。
 */
@DisplayName("AuditLogAspect 审计切面")
class AuditLogAspectTest {

    private AuditLogProperties properties;
    private ApplicationEventPublisher publisher;
    private AuditLogUserProvider userProvider;
    private AuditLogAspect aspect;

    @BeforeEach
    void setUp() {
        properties = new AuditLogProperties();
        properties.setMaxArgsLength(12);
        properties.setMaxResultLength(10);
        publisher = mock(ApplicationEventPublisher.class);
        userProvider = mock(AuditLogUserProvider.class);
        ObjectMapper objectMapper = JsonMapper.builder().build();
        aspect = new AuditLogAspect(properties, publisher, objectMapper, userProvider);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("正常调用采集操作人、代理 IP、截断入参/返回值并发布 AuditLogEvent")
    void shouldCaptureAuditEntryAndPublishEvent() throws Throwable {
        when(userProvider.getCurrentUserId()).thenReturn("1001");
        when(userProvider.getCurrentUserName()).thenReturn("alice");

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.1");
        request.addHeader("User-Agent", "JUnit-Test");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getArgs()).thenReturn(new Object[]{"very-long-argument-payload"});
        when(joinPoint.proceed()).thenReturn("very-long-response");

        AuditLog annotation = SampleService.class.getMethod("fullAudit").getAnnotation(AuditLog.class);
        Object res = aspect.around(joinPoint, annotation);

        assertThat(res).isEqualTo("very-long-response");
        ArgumentCaptor<AuditLogEvent> captor = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(publisher).publishEvent(captor.capture());

        AuditLogEntry entry = captor.getValue().getEntry();
        assertThat(entry.getOperatorId()).isEqualTo("1001");
        assertThat(entry.getOperatorName()).isEqualTo("alice");
        assertThat(entry.getModule()).isEqualTo("订单");
        assertThat(entry.getAction()).isEqualTo("创建");
        assertThat(entry.getClientIp()).isEqualTo("203.0.113.10");
        assertThat(entry.getUserAgent()).isEqualTo("JUnit-Test");
        assertThat(entry.getRequestArgs()).endsWith("...[truncated]");
        assertThat(entry.getResponseData()).endsWith("...[truncated]");
        assertThat(entry.isSuccess()).isTrue();
        assertThat(entry.getErrorMessage()).isNull();
    }

    @Test
    @DisplayName("无 X-Forwarded-For 时回退 X-Real-IP，目标抛异常时记录失败状态且不影响异常向上传播")
    void shouldFallbackToRealIpAndRecordFailure() throws Throwable {
        when(userProvider.getCurrentUserId()).thenThrow(new RuntimeException("no security ctx"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Real-IP", "198.51.100.8");
        request.addHeader("User-Agent", "private-fixture");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getArgs()).thenReturn(new Object[0]);
        when(joinPoint.proceed()).thenThrow(new IllegalArgumentException("bad input"));

        AuditLog annotation = SampleService.class.getMethod("minimalAudit").getAnnotation(AuditLog.class);
        assertThatThrownBy(() -> aspect.around(joinPoint, annotation))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("bad input");

        ArgumentCaptor<AuditLogEvent> captor = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(publisher).publishEvent(captor.capture());
        AuditLogEntry entry = captor.getValue().getEntry();
        assertThat(entry.getClientIp()).isEqualTo("198.51.100.8");
        assertThat(entry.isSuccess()).isFalse();
        assertThat(entry.getErrorMessage()).isEqualTo("IllegalArgumentException").doesNotContain("bad input");
        assertThat(entry.getUserAgent()).isNull();
        assertThat(entry.getRequestArgs()).isNull();
    }

    @Test
    @DisplayName("事件发布失败时静默降级，不打断主业务返回")
    void shouldSwallowPublisherException() throws Throwable {
        when(userProvider.getCurrentUserId()).thenReturn("1002");
        when(userProvider.getCurrentUserName()).thenReturn("bob");
        doThrow(new IllegalStateException("event bus down")).when(publisher).publishEvent(any());

        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getArgs()).thenReturn(new Object[0]);
        when(joinPoint.proceed()).thenReturn("done");

        AuditLog annotation = SampleService.class.getMethod("minimalAudit").getAnnotation(AuditLog.class);
        assertThat(aspect.around(joinPoint, annotation)).isEqualTo("done");
    }

    @Test
    @DisplayName("代理 IP 缺失或无效时记录直连地址，无参和空返回仍发布成功审计")
    void shouldCaptureRemoteAddressWhenForwardingHeadersAreInvalid() throws Throwable {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "unknown");
        request.addHeader("X-Real-IP", " ");
        request.setRemoteAddr("192.0.2.10");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getArgs()).thenReturn(new Object[0]);
        AuditLog annotation = SampleService.class.getMethod("fullAudit").getAnnotation(AuditLog.class);

        assertThat(aspect.around(joinPoint, annotation)).isNull();

        var event = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(publisher).publishEvent(event.capture());
        AuditLogEntry entry = event.getValue().getEntry();
        assertThat(entry.getClientIp()).isEqualTo("192.0.2.10");
        assertThat(entry.getRequestArgs()).isEqualTo("[]");
        assertThat(entry.getResponseData()).isNull();
        assertThat(entry.isSuccess()).isTrue();
    }

    @Test
    @DisplayName("参数和返回值无法序列化时记录占位符，保留业务返回值")
    void shouldRecordSerializationPlaceholderWhenAuditPayloadCannotBeWritten() throws Throwable {
        properties.setMaxArgsLength(100);
        properties.setMaxResultLength(100);
        ObjectMapper mapper = mock(ObjectMapper.class);
        when(mapper.writeValueAsString(any())).thenThrow(mock(JacksonException.class));
        var failingSerializerAspect = new AuditLogAspect(properties, publisher, mapper, userProvider);
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getArgs()).thenReturn(new Object[]{"sample"});
        when(joinPoint.proceed()).thenReturn("done");
        AuditLog annotation = SampleService.class.getMethod("fullAudit").getAnnotation(AuditLog.class);

        assertThat(failingSerializerAspect.around(joinPoint, annotation)).isEqualTo("done");

        var event = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(publisher).publishEvent(event.capture());
        AuditLogEntry entry = event.getValue().getEntry();
        assertThat(entry.getClientIp()).isNull();
        assertThat(entry.getRequestArgs()).isEqualTo("[serialization failed]");
        assertThat(entry.getResponseData()).isEqualTo("[serialization failed]");
        assertThat(entry.isSuccess()).isTrue();
    }

    static class SampleService {

        @AuditLog(module = "订单", action = "创建", logArgs = true, logResult = true)
        public String fullAudit() {
            return "ok";
        }

        @AuditLog(module = "订单", action = "校验", logArgs = false, logResult = false)
        public String minimalAudit() {
            return "ok";
        }
    }
}
