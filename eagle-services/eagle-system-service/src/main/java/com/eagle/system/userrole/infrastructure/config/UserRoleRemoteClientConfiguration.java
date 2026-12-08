package com.eagle.system.userrole.infrastructure.config;

import com.eagle.http.client.support.EagleOAuth2RestServiceClientFactory;
import com.eagle.system.userrole.infrastructure.remote.AuthAccountBlacklistClient;
import com.eagle.system.userrole.infrastructure.remote.AuthAccountClient;
import com.eagle.system.userrole.infrastructure.remote.AuthUserOnlineClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 注册用户角色模块对 {@code eagle-auth-service} 的同步 HTTP 客户端代理。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "microservice", matchIfMissing = true)
class UserRoleRemoteClientConfiguration {

    private static final String AUTH_SERVICE_ID = "auth";
    private static final String REGISTRATION_ID = "system-to-auth";

    @Bean
    AuthUserOnlineClient authUserOnlineClient(EagleOAuth2RestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(AuthUserOnlineClient.class, AUTH_SERVICE_ID, REGISTRATION_ID);
    }

    @Bean
    AuthAccountBlacklistClient authAccountBlacklistClient(EagleOAuth2RestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(AuthAccountBlacklistClient.class, AUTH_SERVICE_ID, REGISTRATION_ID);
    }

    @Bean
    AuthAccountClient authAccountClient(EagleOAuth2RestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(AuthAccountClient.class, AUTH_SERVICE_ID, REGISTRATION_ID);
    }
}
