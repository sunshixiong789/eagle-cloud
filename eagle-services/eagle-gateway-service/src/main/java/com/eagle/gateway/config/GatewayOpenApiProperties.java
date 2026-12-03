package com.eagle.gateway.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 网关 OpenAPI 聚合配置项（{@code eagle.gateway.openapi.*}）。
 *
 * @author eagle
 */
@Data
@ConfigurationProperties(prefix = "eagle.gateway.openapi")
public class GatewayOpenApiProperties {

    /**
     * 是否通过注册中心发现下游 OpenAPI 实例，默认开启（local/prod 可关闭）。
     */
    private boolean discoveryEnabled = true;

    /**
     * 静态文档目标映射（key 为 alias，value 为下游根地址），用于无注册中心时的本地聚合回退。
     */
    private Map<String, URI> staticTargets = new LinkedHashMap<>();
}
