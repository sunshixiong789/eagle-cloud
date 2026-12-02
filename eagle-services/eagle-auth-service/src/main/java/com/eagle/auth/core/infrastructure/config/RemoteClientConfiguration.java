package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.infrastructure.remote.SystemAuthorizationClient;
import com.eagle.auth.core.infrastructure.remote.SystemUserSyncClient;
import com.eagle.http.client.support.EagleOAuth2RestServiceClientFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 注册 auth-service 对 system-service 的同步 HTTP 客户端代理。
 * <p>
 * 通过 Consul 发现 {@code system} 服务，RestClient Starter 提供负载均衡和服务身份令牌。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "eagle.authorization.system", name = "enabled", havingValue = "true")
class RemoteClientConfiguration {

    private static final String SYSTEM_SERVICE_ID = "system";
    private static final String REGISTRATION_ID = "auth-to-system";

    @Bean
    SystemAuthorizationClient systemAuthorizationClient(EagleOAuth2RestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(SystemAuthorizationClient.class, SYSTEM_SERVICE_ID, REGISTRATION_ID);
    }

    @Bean
    SystemUserSyncClient systemUserSyncClient(EagleOAuth2RestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(SystemUserSyncClient.class, SYSTEM_SERVICE_ID, REGISTRATION_ID);
    }
}
