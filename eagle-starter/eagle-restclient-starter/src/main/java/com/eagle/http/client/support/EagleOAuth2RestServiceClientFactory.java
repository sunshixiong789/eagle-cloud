package com.eagle.http.client.support;

import com.eagle.http.client.interceptor.PropagatingHeadersClientHttpRequestInterceptor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.ClientCredentialsOAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.util.Assert;

/**
 * 为显式绑定注册 ID 的服务代理使用应用身份，令牌生命周期由 Spring Security 管理；
 * 单体模式下若目标服务走进程内直调，则跳过服务令牌申请并直接调度进程内传输层。
 */
public class EagleOAuth2RestServiceClientFactory {

    private final EagleRestServiceClientFactory proxyFactory;
    private final @Nullable ClientRegistrationRepository registrations;
    private final @Nullable OAuth2AuthorizedClientService authorizedClients;
    private final @Nullable AuthorizedClientServiceOAuth2AuthorizedClientManager manager;

    public EagleOAuth2RestServiceClientFactory(EagleRestServiceClientFactory proxyFactory,
                                               @Nullable ClientRegistrationRepository registrations,
                                               @Nullable OAuth2AuthorizedClientService authorizedClients,
                                               @Nullable OAuth2AccessTokenResponseClient<OAuth2ClientCredentialsGrantRequest> tokens) {
        this.proxyFactory = proxyFactory;
        this.registrations = registrations;
        this.authorizedClients = authorizedClients;
        if (registrations != null && authorizedClients != null && tokens != null) {
            var clientManager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
            var provider = new ClientCredentialsOAuth2AuthorizedClientProvider();
            provider.setAccessTokenResponseClient(tokens);
            clientManager.setAuthorizedClientProvider(provider);
            this.manager = clientManager;
        } else {
            this.manager = null;
        }
    }

    public <T> T createLoadBalancedClient(Class<T> serviceType, String serviceId, String registrationId) {
        if (proxyFactory.isInProcessService(serviceId)) {
            return proxyFactory.createLoadBalancedClient(serviceType, serviceId, builder ->
                    builder.requestInterceptors(interceptors -> interceptors.replaceAll(interceptor ->
                            interceptor instanceof PropagatingHeadersClientHttpRequestInterceptor propagation
                                    ? propagation.withoutAuthorization() : interceptor)));
        }

        ClientRegistrationRepository repo = registrations;
        OAuth2AuthorizedClientService clients = authorizedClients;
        AuthorizedClientServiceOAuth2AuthorizedClientManager clientManager = manager;
        Assert.state(repo != null && clients != null && clientManager != null,
                () -> "OAuth2 client infrastructure is required for remote service: " + serviceId);

        ClientRegistration registration = repo.findByRegistrationId(registrationId);
        Assert.state(registration != null, () -> "Missing OAuth2 client registration: " + registrationId);
        Assert.hasText(registration.getClientSecret(), "Missing OAuth2 client secret for registration: " + registrationId);
        Assert.state(AuthorizationGrantType.CLIENT_CREDENTIALS.equals(registration.getAuthorizationGrantType()),
                () -> "OAuth2 client registration must use client_credentials: " + registrationId);

        var principal = UsernamePasswordAuthenticationToken.unauthenticated(registration.getClientId(), null);
        var oauth = new OAuth2ClientHttpRequestInterceptor(clientManager);
        oauth.setClientRegistrationIdResolver(request -> registrationId);
        oauth.setPrincipalResolver(request -> principal);
        oauth.setAuthorizationFailureHandler(OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(clients));

        return proxyFactory.createLoadBalancedClient(serviceType, serviceId, builder ->
                builder.requestInterceptors(interceptors -> {
                    interceptors.replaceAll(interceptor ->
                            interceptor instanceof PropagatingHeadersClientHttpRequestInterceptor propagation
                                    ? propagation.withoutAuthorization() : interceptor);
                    interceptors.add(oauth);
                }));
    }
}
