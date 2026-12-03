package com.eagle.common.alert;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link WebhookAlertService} 单元测试。
 */
@DisplayName("WebhookAlertService")
class WebhookAlertServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpClient httpClient;
    private AlertWebhookProperties properties;
    private ListAppender<ILoggingEvent> loggingAlertAppender;
    private ListAppender<ILoggingEvent> webhookAppender;

    @BeforeEach
    void setUp() {
        httpClient = mock(HttpClient.class);
        properties = new AlertWebhookProperties();
        properties.setUrl("https://hooks.example.com/alert");

        loggingAlertAppender = attachAppender(LoggingAlertService.class);
        webhookAppender = attachAppender(WebhookAlertService.class);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(LoggingAlertService.class)).detachAppender(loggingAlertAppender);
        ((Logger) LoggerFactory.getLogger(WebhookAlertService.class)).detachAppender(webhookAppender);
    }

    @Test
    @DisplayName("GENERIC 格式发送完整结构化 JSON 且携带 Bearer Token 并保留日志")
    void sendsGenericJsonWithBearerAndLogs() throws Exception {
        properties.setFormat(WebhookFormat.GENERIC);
        properties.setBearerToken("secret-token");
        mockStatus(200);
        WebhookAlertService service = new WebhookAlertService(properties, objectMapper, httpClient);

        AlertEvent event = new AlertEvent(
                AlertSeverity.CRITICAL,
                "eagle-system-service",
                "mq-dlq",
                "Dead letter",
                "message failed 16 times",
                Map.of("eventId", "evt-1"),
                new IllegalStateException("boom"),
                Instant.parse("2026-12-03T12:00:00Z"));

        service.send(event);

        assertThat(loggingAlertAppender.list).hasSize(1);
        HttpRequest sent = captureRequest();
        assertThat(sent.uri().toString()).isEqualTo("https://hooks.example.com/alert");
        assertThat(sent.headers().firstValue("Content-Type")).contains("application/json");
        assertThat(sent.headers().firstValue("Authorization")).contains("Bearer secret-token");

        JsonNode json = objectMapper.readTree(readBody(sent));
        assertThat(json.path("severity").asString()).isEqualTo("CRITICAL");
        assertThat(json.path("source").asString()).isEqualTo("eagle-system-service");
        assertThat(json.path("category").asString()).isEqualTo("mq-dlq");
        assertThat(json.path("title").asString()).isEqualTo("Dead letter");
        assertThat(json.path("message").asString()).isEqualTo("message failed 16 times");
        assertThat(json.path("contexts").path("eventId").asString()).isEqualTo("evt-1");
        assertThat(json.path("occurredAt").asString()).isEqualTo("2026-12-03T12:00:00Z");
        assertThat(json.path("exception").asString()).contains("IllegalStateException: boom");
    }

    @Test
    @DisplayName("FEISHU / DINGTALK / WECOM / SLACK 四种模板格式生成正确载荷")
    void sendsPlatformSpecificPayloads() throws Exception {
        mockStatus(200);
        AlertEvent event = sampleEvent(AlertSeverity.ERROR);

        properties.setFormat(WebhookFormat.FEISHU);
        new WebhookAlertService(properties, objectMapper, httpClient).send(event);
        JsonNode feishu = objectMapper.readTree(readBody(captureRequest(1)));
        assertThat(feishu.path("msg_type").asString()).isEqualTo("text");
        assertThat(feishu.path("content").path("text").asString()).contains("title-1");

        properties.setFormat(WebhookFormat.DINGTALK);
        new WebhookAlertService(properties, objectMapper, httpClient).send(event);
        JsonNode dingtalk = objectMapper.readTree(readBody(captureRequest(2)));
        assertThat(dingtalk.path("msgtype").asString()).isEqualTo("text");
        assertThat(dingtalk.path("text").path("content").asString()).contains("title-1");

        properties.setFormat(WebhookFormat.WECOM);
        new WebhookAlertService(properties, objectMapper, httpClient).send(event);
        JsonNode wecom = objectMapper.readTree(readBody(captureRequest(3)));
        assertThat(wecom.path("msgtype").asString()).isEqualTo("text");
        assertThat(wecom.path("text").path("content").asString()).contains("title-1");

        properties.setFormat(WebhookFormat.SLACK);
        new WebhookAlertService(properties, objectMapper, httpClient).send(event);
        JsonNode slack = objectMapper.readTree(readBody(captureRequest(4)));
        assertThat(slack.path("text").asString()).contains("title-1");
    }

    @Test
    @DisplayName("低于 minSeverity 或 URL 为空时不发 HTTP 请求但保留日志")
    void skipsDispatchBelowSeverityOrBlankUrl() throws Exception {
        properties.setMinSeverity(AlertSeverity.ERROR);
        WebhookAlertService service = new WebhookAlertService(properties, objectMapper, httpClient);

        service.send(sampleEvent(AlertSeverity.WARN));
        service.send(null);
        verify(httpClient, never()).send(any(), any());
        assertThat(loggingAlertAppender.list).hasSize(1);

        properties.setUrl("   ");
        service.send(sampleEvent(AlertSeverity.CRITICAL));
        verify(httpClient, never()).send(any(), any());
    }

    @Test
    @DisplayName("HTTP 返回非 2xx 或抛异常时记 WARN 日志且不向外抛出")
    void swallowsNon2xxAndExceptions() throws Exception {
        mockStatus(500);
        WebhookAlertService service = new WebhookAlertService(properties, objectMapper, httpClient);
        assertThatCode(() -> service.send(sampleEvent(AlertSeverity.ERROR))).doesNotThrowAnyException();

        when(httpClient.send(any(), any())).thenThrow(new IOException("connection refused"));
        assertThatCode(() -> service.send(sampleEvent(AlertSeverity.ERROR))).doesNotThrowAnyException();

        assertThat(webhookAppender.list).extracting(ILoggingEvent::getLevel)
                .containsOnly(Level.WARN);
        assertThat(webhookAppender.list).hasSize(2);
    }

    @Test
    @DisplayName("InterruptedException 时恢复中断标记并吞掉异常")
    void restoresInterruptFlagOnInterruptedException() throws Exception {
        when(httpClient.send(any(), any())).thenThrow(new InterruptedException("interrupted"));
        WebhookAlertService service = new WebhookAlertService(properties, objectMapper, httpClient);

        try {
            assertThatCode(() -> service.send(sampleEvent(AlertSeverity.ERROR))).doesNotThrowAnyException();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @SuppressWarnings("unchecked")
    private void mockStatus(int statusCode) throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(statusCode);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
    }

    @SuppressWarnings("unchecked")
    private HttpRequest captureRequest() throws Exception {
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(captor.capture(), any(HttpResponse.BodyHandler.class));
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private HttpRequest captureRequest(int invocations) throws Exception {
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient, org.mockito.Mockito.times(invocations))
                .send(captor.capture(), any(HttpResponse.BodyHandler.class));
        return captor.getValue();
    }

    private static AlertEvent sampleEvent(AlertSeverity severity) {
        return new AlertEvent(severity, "eagle-auth-service", "auth", "title-1", "msg-1", Map.of(), null, null);
    }

    private static ListAppender<ILoggingEvent> attachAppender(Class<?> loggerClass) {
        Logger logger = (Logger) LoggerFactory.getLogger(loggerClass);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private static String readBody(HttpRequest request) throws Exception {
        HttpRequest.BodyPublisher publisher = request.bodyPublisher().orElseThrow();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CompletableFuture<Void> done = new CompletableFuture<>();
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                byte[] bytes = new byte[item.remaining()];
                item.get(bytes);
                out.writeBytes(bytes);
            }

            @Override
            public void onError(Throwable throwable) {
                done.completeExceptionally(throwable);
            }

            @Override
            public void onComplete() {
                done.complete(null);
            }
        });
        done.get();
        return out.toString(StandardCharsets.UTF_8);
    }
}
