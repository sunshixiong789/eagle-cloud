package com.eagle.http.client.support;

import com.eagle.http.client.interceptor.PropagatingHeadersClientHttpRequestInterceptor;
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
 * 为显式绑定注册 ID 的服务代理使用应用身份，令牌生命周期由 Spring Security 管理。
 */
public class EagleOAuth2RestServiceClientFactory {

    private final EagleRestServiceClientFactory proxyFactory;
    private final ClientRegistrationRepository registrations;
    private final OAuth2AuthorizedClientService authorizedClients;
    private final AuthorizedClientServiceOAuth2AuthorizedClientManager manager;

    public EagleOAuth2RestServiceClientFactory(EagleRestServiceClientFactory proxyFactory,
                                               ClientRegistrationRepository registrations,
                                               OAuth2AuthorizedClientService authorizedClients,
                                               OAuth2AccessTokenResponseClient<OAuth2ClientCredentialsGrantRequest> tokens) {
        this.proxyFactory = proxyFactory;
        this.registrations = registrations;
        this.authorizedClients = authorizedClients;
        this.manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        var provider = new ClientCredentialsOAuth2AuthorizedClientProvider();
        provider.setAccessTokenResponseClient(tokens);
        manager.setAuthorizedClientProvider(provider);
    }

    public <T> T createLoadBalancedClient(Class<T> serviceType, String serviceId, String registrationId) {
        ClientRegistration registration = registrations.findByRegistrationId(registrationId);
        Assert.state(registration != null, () -> "Missing OAuth2 client registration: " + registrationId);
        Assert.hasText(registration.getClientSecret(), "Missing OAuth2 client secret for registration: " + registrationId);
        Assert.state(AuthorizationGrantType.CLIENT_CREDENTIALS.equals(registration.getAuthorizationGrantType()),
                () -> "OAuth2 client registration must use client_credentials: " + registrationId);

        var principal = UsernamePasswordAuthenticationToken.unauthenticated(registration.getClientId(), null);
        var oauth = new OAuth2ClientHttpRequestInterceptor(manager);
        oauth.setClientRegistrationIdResolver(request -> registrationId);
        oauth.setPrincipalResolver(request -> principal);
        oauth.setAuthorizationFailureHandler(OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(authorizedClients));

        return proxyFactory.createLoadBalancedClient(serviceType, serviceId, builder ->
                builder.requestInterceptors(interceptors -> {
                    interceptors.replaceAll(interceptor ->
                            interceptor instanceof PropagatingHeadersClientHttpRequestInterceptor propagation
                                    ? propagation.withoutAuthorization() : interceptor);
                    interceptors.add(oauth);
                }));
    }
}
