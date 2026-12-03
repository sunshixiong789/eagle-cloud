package com.eagle.common.alert;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 基于 HTTP Webhook 的 {@link AlertService} 实现。
 *
 * <p>每次调用先委托 {@link LoggingAlertService} 记录结构化 ERROR 日志，确保本地日志文件与 MDC 留痕不丢失；
 * 当告警级别达到 {@link AlertWebhookProperties#getMinSeverity()} 且配置了有效的 Webhook URL 时，
 * 按 {@link AlertWebhookProperties#getFormat()} 发送 HTTP POST 通知。
 *
 * <p>所有异常及非 2xx 响应均只记录 WARN 日志并吞掉异常，避免告警通道故障影响主业务流程。
 *
 * @author eagle
 */
@Slf4j
public class WebhookAlertService implements AlertService {

    private final AlertWebhookProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final LoggingAlertService loggingAlertService = new LoggingAlertService();

    public WebhookAlertService(AlertWebhookProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build());
    }

    WebhookAlertService(AlertWebhookProperties properties, ObjectMapper objectMapper, HttpClient httpClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public void send(@Nullable AlertEvent event) {
        if (event == null) {
            return;
        }
        loggingAlertService.send(event);
        if (!shouldDispatch(event)) {
            return;
        }
        String url = properties.getUrl();
        if (url == null || url.isBlank()) {
            return;
        }
        try {
            String body = objectMapper.writeValueAsString(buildPayload(event));
            HttpRequest request = buildRequest(url.trim(), body);
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("webhook alert returned non-2xx status={}, category={}, title={}",
                        response.statusCode(), event.category(), event.title());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("webhook alert interrupted, category={}, title={}", event.category(), event.title(), ex);
        } catch (Exception ex) {
            log.warn("webhook alert failed, category={}, title={}", event.category(), event.title(), ex);
        }
    }

    private boolean shouldDispatch(AlertEvent event) {
        return event.severity().ordinal() >= properties.getMinSeverity().ordinal();
    }

    private HttpRequest buildRequest(String url, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(properties.getReadTimeout())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        String token = properties.getBearerToken();
        if (token != null && !token.isBlank()) {
            builder.header("Authorization", "Bearer " + token.trim());
        }
        return builder.build();
    }

    private Map<String, Object> buildPayload(AlertEvent event) {
        WebhookFormat format = properties.getFormat();
        return switch (format) {
            case GENERIC -> buildGenericPayload(event);
            case FEISHU -> Map.of("msg_type", "text", "content", Map.of("text", formatText(event)));
            case DINGTALK, WECOM -> Map.of("msgtype", "text", "text", Map.of("content", formatText(event)));
            case SLACK -> Map.of("text", formatText(event));
        };
    }

    private Map<String, Object> buildGenericPayload(AlertEvent event) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("severity", event.severity().name());
        payload.put("source", event.source());
        payload.put("category", event.category());
        payload.put("title", event.title());
        payload.put("message", event.message());
        payload.put("contexts", event.contexts() != null ? event.contexts() : Map.of());
        payload.put("occurredAt", event.occurredAt().toString());
        Throwable cause = event.cause();
        if (cause != null) {
            payload.put("exception", cause.getClass().getName() + ": " + cause.getMessage());
        }
        return payload;
    }

    private String formatText(AlertEvent event) {
        StringBuilder sb = new StringBuilder();
        sb.append('[').append(event.severity()).append("][").append(event.source()).append("][")
                .append(event.category()).append("] ").append(event.title()).append('\n')
                .append(event.message());
        Map<String, String> contexts = event.contexts();
        if (contexts != null && !contexts.isEmpty()) {
            sb.append("\ncontexts: ").append(contexts);
        }
        Throwable cause = event.cause();
        if (cause != null) {
            sb.append("\nexception: ").append(cause.getClass().getName()).append(": ").append(cause.getMessage());
        }
        return sb.toString();
    }
}
