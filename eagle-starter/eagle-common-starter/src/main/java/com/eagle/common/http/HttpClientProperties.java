package com.eagle.common.http;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Eagle HTTP 客户端共享配置属性。
 *
 * <p>配置前缀：{@code eagle.http-client.*}
 *
 * @author eagle
 */
@Data
@ConfigurationProperties(prefix = "eagle.http-client")
public class HttpClientProperties {

    /**
     * 连接超时，默认 2 秒。
     */
    private Duration connectTimeout = Duration.ofSeconds(2);

    /**
     * 读取超时，默认 5 秒。
     */
    private Duration readTimeout = Duration.ofSeconds(5);

    /**
     * 是否启用项目统一错误转换。
     */
    private boolean errorHandlerEnabled = true;

    /**
     * 是否启用请求/响应体缓冲，便于错误处理和日志组件重复读取。
     */
    private boolean bufferContent = true;

    /**
     * 是否透传全链路压测 Header。
     */
    private boolean pressureTestHeaderEnabled = true;

    /**
     * 从当前入站请求自动透传到下游的 Header。
     */
    private List<String> propagatedHeaders = new ArrayList<>(
            List.of("Authorization", "Accept-Language", "X-Request-Id", "X-Correlation-Id"));

    /**
     * 是否将所有通过 {@code createLoadBalancedClient} 创建的服务间调用均转为进程内直调（单体模式使用）。
     */
    private boolean inProcessAll = false;

    /**
     * 指定走进程内直调的服务名列表（支持混合部署场景按 serviceId 精确启用）。
     */
    private List<String> inProcessServices = new ArrayList<>();

    /**
     * 判断目标 {@code serviceId} 是否应走进程内直调。
     *
     * @param serviceId 服务名或 {@code http://serviceId}
     * @return {@code true} 表示走进程内直调
     */
    public boolean isInProcessService(String serviceId) {
        if (inProcessAll) {
            return true;
        }
        if (inProcessServices.isEmpty()) {
            return false;
        }
        String normalized = normalizeServiceId(serviceId);
        for (String candidate : inProcessServices) {
            if (candidate != null && !candidate.isBlank()
                    && normalized.equalsIgnoreCase(normalizeServiceId(candidate))) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeServiceId(String value) {
        String trimmed = value.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://")) {
            trimmed = trimmed.substring("http://".length());
        } else if (lower.startsWith("https://")) {
            trimmed = trimmed.substring("https://".length());
        }
        int slash = trimmed.indexOf('/');
        return slash >= 0 ? trimmed.substring(0, slash) : trimmed;
    }

}
