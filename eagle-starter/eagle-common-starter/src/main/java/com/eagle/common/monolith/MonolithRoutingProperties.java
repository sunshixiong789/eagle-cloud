package com.eagle.common.monolith;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 单体模式服务前缀透明剥离配置（{@code eagle.monolith.routing.*}）。
 */
@Data
@ConfigurationProperties(prefix = "eagle.monolith.routing")
public class MonolithRoutingProperties {

    /**
     * 是否启用服务前缀自动剥离，默认开启。
     */
    private boolean stripPrefixEnabled = true;

    /**
     * 需要剥离的服务前缀列表（须以 {@code /} 开头、不带末尾 {@code /}）。
     */
    private List<String> stripPrefixes = List.of("/auth", "/system");
}
