package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.infrastructure.remote.SystemAuthorizationClient;
import com.eagle.auth.core.infrastructure.remote.SystemUserSyncClient;
import com.eagle.http.client.support.EagleRestServiceClientFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 注册 auth-service 对 system-service 的同步 HTTP 客户端代理。
 * <p>
 * 通过 Consul 发现 {@code system} 服务，RestClient Starter 提供负载均衡和请求头透传。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "eagle.authorization.system", name = "enabled", havingValue = "true")
class RemoteClientConfiguration {

    private static final String SYSTEM_SERVICE_ID = "system";

    @Bean
    SystemAuthorizationClient systemAuthorizationClient(EagleRestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(SystemAuthorizationClient.class, SYSTEM_SERVICE_ID);
    }

    @Bean
    SystemUserSyncClient systemUserSyncClient(EagleRestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(SystemUserSyncClient.class, SYSTEM_SERVICE_ID);
    }
}
