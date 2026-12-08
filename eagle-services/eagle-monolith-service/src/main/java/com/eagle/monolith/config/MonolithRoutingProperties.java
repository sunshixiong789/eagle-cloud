package com.eagle.monolith.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 单体模式路由前缀兼容配置（{@code eagle.monolith.routing.*}）。
 *
 * <p>用于在去掉 Gateway 后将携带原服务前缀（如 {@code /auth/userinfo}、{@code /system/users}、
 * {@code /system/ws-stomp/**}）的请求在进程内透明剥离首段前缀。
 */
@Data
@ConfigurationProperties(prefix = "eagle.monolith.routing")
public class MonolithRoutingProperties {

    /**
     * 是否启用路径前缀自动剥离，默认开启。
     */
    private boolean stripPrefixEnabled = true;

    /**
     * 需要剥离的服务前缀列表（须以 {@code /} 开头、不带末尾 {@code /}）。
     */
    private List<String> stripPrefixes = List.of("/auth", "/system");
}
