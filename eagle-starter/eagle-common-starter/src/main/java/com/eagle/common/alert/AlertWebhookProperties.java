package com.eagle.common.alert;

import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Webhook 告警推送配置（前缀 {@code eagle.alert.webhook}）。
 *
 * <p>遵循 Starter 无总开关约定：配置了非空的 {@link #url} 即启用 Webhook 推送，
 * 未配置时保持由 {@link LoggingAlertService} 兜底。
 *
 * @author eagle
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "eagle.alert.webhook")
public class AlertWebhookProperties {

    /** Webhook 接收地址（例如飞书/钉钉/企微/Slack 机器人地址或自建接收端）。 */
    private @Nullable String url;

    /** Webhook 载荷格式，默认通用 JSON。 */
    private WebhookFormat format = WebhookFormat.GENERIC;

    /** 可选鉴权 Bearer Token，非空时写入 {@code Authorization: Bearer <token>} 头。 */
    private @Nullable String bearerToken;

    /** 触发 Webhook 推送的最低告警级别，默认仅推送 {@link AlertSeverity#ERROR} 及以上。 */
    private AlertSeverity minSeverity = AlertSeverity.ERROR;

    /** 建立 HTTP 连接超时时间，默认 3 秒。 */
    private Duration connectTimeout = Duration.ofSeconds(3);

    /** 单次 HTTP 请求超时时间，默认 5 秒。 */
    private Duration readTimeout = Duration.ofSeconds(5);
}
