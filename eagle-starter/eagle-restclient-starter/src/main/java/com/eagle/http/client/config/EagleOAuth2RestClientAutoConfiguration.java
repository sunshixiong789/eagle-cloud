package com.eagle.http.client.config;

import com.eagle.common.http.HttpClientProperties;
import com.eagle.http.client.support.EagleOAuth2RestServiceClientFactory;
import com.eagle.http.client.support.EagleRestServiceClientFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.RestClient;

@AutoConfiguration(after = EagleRestClientAutoConfiguration.class,
        afterName = "org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration")
@ConditionalOnClass(RestClientClientCredentialsTokenResponseClient.class)
@Conditional(EagleOAuth2RestClientAutoConfiguration.OnOAuth2OrInProcessCondition.class)
public class EagleOAuth2RestClientAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public EagleOAuth2RestServiceClientFactory eagleOAuth2RestServiceClientFactory(
            EagleRestServiceClientFactory proxyFactory,
            ObjectProvider<ClientRegistrationRepository> registrationsProvider,
            ObjectProvider<OAuth2AuthorizedClientService> authorizedClientsProvider,
            HttpClientProperties properties) {
        ClientRegistrationRepository registrations = registrationsProvider.getIfAvailable();
        OAuth2AuthorizedClientService authorizedClients = authorizedClientsProvider.getIfAvailable();
        RestClientClientCredentialsTokenResponseClient tokens = null;
        if (registrations != null && authorizedClients != null) {
            tokens = new RestClientClientCredentialsTokenResponseClient();
            tokens.setRestClient(tokenEndpointClientBuilder(properties).build());
        }
        return new EagleOAuth2RestServiceClientFactory(proxyFactory, registrations, authorizedClients, tokens);
    }

    static RestClient.Builder tokenEndpointClientBuilder(HttpClientProperties properties) {
        // 令牌端点使用独立 transport，避免用户凭据透传及取令牌时递归触发 OAuth 拦截器。
        HttpClientSettings settings = HttpClientSettings.defaults()
                .withTimeouts(properties.getConnectTimeout(), properties.getReadTimeout())
                .withRedirects(HttpRedirects.DONT_FOLLOW);
        var errorHandler = new OAuth2ErrorResponseErrorHandler();
        return RestClient.builder()
                .requestFactory(ClientHttpRequestFactoryBuilder.detect().build(settings))
                .configureMessageConverters(converters -> {
                    converters.addCustomConverter(new FormHttpMessageConverter());
                    converters.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter());
                })
                .defaultStatusHandler(HttpStatusCode::isError,
                        (request, response) -> errorHandler.handleError(request.getURI(), request.getMethod(), response));
    }

    static final class OnOAuth2OrInProcessCondition extends AnyNestedCondition {

        OnOAuth2OrInProcessCondition() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnBean({ClientRegistrationRepository.class, OAuth2AuthorizedClientService.class})
        static class OAuth2ClientsPresent {
        }

        @ConditionalOnProperty(prefix = "eagle.http-client", name = "in-process-all", havingValue = "true")
        static class InProcessAllEnabled {
        }

        @ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "monolith")
        static class MonolithDeploymentMode {
        }
    }
}
