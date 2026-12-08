package com.eagle.system.operations.infrastructure.config;

import com.eagle.http.client.support.EagleOAuth2RestServiceClientFactory;
import com.eagle.system.operations.infrastructure.remote.AuthOnlineUserClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 注册运维模块对 {@code eagle-auth-service} 的同步 HTTP 客户端代理。
 */
@Configuration(proxyBeanMethods = false)
class OperationsRemoteClientConfiguration {

    private static final String AUTH_SERVICE_ID = "auth";
    private static final String REGISTRATION_ID = "system-to-auth";

    @Bean
    AuthOnlineUserClient authOnlineUserClient(EagleOAuth2RestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(AuthOnlineUserClient.class, AUTH_SERVICE_ID, REGISTRATION_ID);
    }
}
