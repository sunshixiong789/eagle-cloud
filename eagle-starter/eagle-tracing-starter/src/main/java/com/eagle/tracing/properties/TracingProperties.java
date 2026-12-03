package com.eagle.tracing.properties;

import lombok.Data;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 链路追踪配置属性（基于 OpenTelemetry / OTLP）。
 *
 * @author eagle
 */
@Data
@ConfigurationProperties(prefix = "eagle.tracing")
public class TracingProperties {

    /**
     * OTLP 上报配置。
     */
    @NestedConfigurationProperty
    private Otlp otlp = new Otlp();

    /**
     * 采样率，范围 0.0 ~ 1.0，默认全采样。
     * 生产环境建议设为 0.1（10% 采样）以降低开销。
     */
    private float samplingProbability = 1.0f;

    @Data
    public static class Otlp {

        /**
         * OTLP HTTP/protobuf Trace 上报端点，如 {@code http://tempo:4318/v1/traces}。
         * 为空或空白时不启用 OTLP 导出。
         */
        private @Nullable String endpoint;

        /**
         * OTLP 上报超时时间，默认 10 秒。
         */
        private Duration timeout = Duration.ofSeconds(10);

        /**
         * 请求压缩方式（{@code gzip} 或 {@code none}），默认 {@code gzip}。
         */
        private String compression = "gzip";

        /**
         * 附加请求头（例如多租户或 Collector 鉴权 Header）。
         */
        private Map<String, String> headers = new LinkedHashMap<>();
    }
}
