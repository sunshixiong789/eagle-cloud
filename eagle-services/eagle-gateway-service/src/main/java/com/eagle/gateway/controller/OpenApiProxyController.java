package com.eagle.gateway.controller;

import com.eagle.gateway.config.GatewayOpenApiConfig;
import com.eagle.gateway.config.GatewayOpenApiProperties;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.util.Map;

/**
 * 网关 OpenAPI 文档代理与 {@code servers} 改写控制器。
 *
 * <p>根据 Consul 实例 metadata 中的 {@code spring-doc=<alias>}（或本地静态映射
 * {@code eagle.gateway.openapi.static-targets}）定位下游服务，
 * 拉取其 {@code /v3/api-docs} 并把 {@code servers[0].url} 改写为「网关外部地址 + /{alias}」，
 * 使 Swagger UI "Try it out" 始终经网关路由。
 *
 * @author eagle
 */
@Slf4j
@RestController
@EnableConfigurationProperties(GatewayOpenApiProperties.class)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true", matchIfMissing = true)
public class OpenApiProxyController {

    private static final String SERVERS_FIELD = "servers";
    private static final String URL_FIELD = "url";
    private static final String DESCRIPTION_FIELD = "description";
    private static final String DESCRIPTION_VALUE = "Via gateway";

    private final ObjectProvider<DiscoveryClient> discoveryClientProvider;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final GatewayOpenApiProperties properties;

    public OpenApiProxyController(ObjectProvider<DiscoveryClient> discoveryClientProvider,
                                  RestClient.Builder restClientBuilder,
                                  ObjectMapper objectMapper,
                                  GatewayOpenApiProperties properties) {
        this.discoveryClientProvider = discoveryClientProvider;
        this.restClient = restClientBuilder.build();
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @GetMapping(
            value = "/v3/api-docs/{alias:(?!swagger-config$).+}",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<byte[]> proxyApiDocs(@PathVariable String alias, HttpServletRequest request) {
        URI targetBaseUri = resolveTargetBaseUri(alias);
        if (targetBaseUri == null) {
            return ResponseEntity.notFound().build();
        }
        URI docsUri = targetBaseUri.resolve(GatewayOpenApiConfig.API_DOCS_PATH);
        byte[] rawBody = restClient.get()
                .uri(docsUri)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(byte[].class);
        if (rawBody == null) {
            return ResponseEntity.notFound().build();
        }
        String externalBase = resolveExternalBase(request);
        String serverUrl = externalBase + "/" + alias;
        byte[] rewritten = rewriteServers(rawBody, serverUrl);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(rewritten);
    }

    private @Nullable URI resolveTargetBaseUri(String alias) {
        if (properties.isDiscoveryEnabled()) {
            DiscoveryClient discoveryClient = discoveryClientProvider.getIfAvailable();
            if (discoveryClient != null) {
                ServiceInstance instance = findInstanceByAlias(discoveryClient, alias);
                if (instance != null) {
                    return instance.getUri();
                }
            }
        }
        return properties.getStaticTargets().get(alias);
    }

    private @Nullable ServiceInstance findInstanceByAlias(DiscoveryClient discoveryClient, String alias) {
        for (String serviceId : discoveryClient.getServices()) {
            for (ServiceInstance instance : discoveryClient.getInstances(serviceId)) {
                Map<String, String> metadata = instance.getMetadata();
                if (metadata != null && alias.equals(metadata.get(GatewayOpenApiConfig.METADATA_KEY))) {
                    return instance;
                }
            }
        }
        return null;
    }

    String resolveExternalBase(HttpServletRequest request) {
        String proto = firstValue(request.getHeader("X-Forwarded-Proto"));
        String host = firstValue(request.getHeader("X-Forwarded-Host"));
        if (proto != null && host != null) {
            return proto + "://" + host;
        }
        String scheme = request.getScheme();
        String serverName = request.getServerName();
        int port = request.getServerPort();
        if (scheme == null || serverName == null) {
            return "";
        }
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443)
                || port <= 0;
        return defaultPort ? scheme + "://" + serverName : scheme + "://" + serverName + ":" + port;
    }

    byte[] rewriteServers(byte[] body, String serverUrl) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (!(root instanceof ObjectNode obj)) {
                return body;
            }
            obj.putArray(SERVERS_FIELD)
                    .addObject()
                    .put(URL_FIELD, serverUrl)
                    .put(DESCRIPTION_FIELD, DESCRIPTION_VALUE);
            return objectMapper.writeValueAsBytes(obj);
        } catch (Exception ex) {
            log.warn("Failed to rewrite OpenAPI servers field for url={}, keep original body", serverUrl, ex);
            return body;
        }
    }

    private @Nullable String firstValue(@Nullable String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        int comma = header.indexOf(',');
        String first = comma > 0 ? header.substring(0, comma) : header;
        String trimmed = first.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
