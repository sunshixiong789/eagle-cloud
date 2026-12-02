package com.eagle.system.base.infrastructure.config;

import com.eagle.http.client.support.EagleOAuth2RestServiceClientFactory;
import com.eagle.system.base.infrastructure.remote.AuthAccountBlacklistClient;
import com.eagle.system.base.infrastructure.remote.AuthAccountClient;
import com.eagle.system.base.infrastructure.remote.AuthOnlineUserClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 注册 base 模块对 auth-service 的同步 HTTP 客户端代理。
 * <p>
 * 通过 Consul 发现 {@code auth} 服务，RestClient Starter 提供负载均衡和服务身份令牌。
 */
@Configuration(proxyBeanMethods = false)
class RemoteClientConfiguration {

    private static final String AUTH_SERVICE_ID = "auth";
    private static final String REGISTRATION_ID = "system-to-auth";

    @Bean
    AuthOnlineUserClient authOnlineUserClient(EagleOAuth2RestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(AuthOnlineUserClient.class, AUTH_SERVICE_ID, REGISTRATION_ID);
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
