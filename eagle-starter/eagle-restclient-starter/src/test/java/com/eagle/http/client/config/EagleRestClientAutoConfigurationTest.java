package com.eagle.http.client.config;

import com.eagle.common.exception.ConflictException;
import com.eagle.common.exception.codes.ExternalErrorCode;
import com.eagle.common.http.HttpClientProperties;
import com.eagle.http.client.error.EagleResponseErrorHandler;
import com.eagle.http.client.interceptor.PropagatingHeadersClientHttpRequestInterceptor;
import com.eagle.http.client.support.EagleOAuth2RestServiceClientFactory;
import com.eagle.http.client.support.EagleRestClientCustomizer;
import com.eagle.http.client.support.EagleRestServiceClientFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.cloud.client.loadbalancer.LoadBalancerAutoConfiguration;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.net.URI;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * {@link EagleRestClientAutoConfiguration} 自动配置测试。
 *
 * @author eagle
 */
class EagleRestClientAutoConfigurationTest {

    private static final URI ORDERS_URL = URI.create("https://inventory.example/orders/42");
    private static final String CONFLICT_BODY = """
            {"status":409,"message":"库存订单冲突","errorCode":10042}
            """;

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    RestClientAutoConfiguration.class,
                    EagleRestClientAutoConfiguration.class,
                    OAuth2ClientAutoConfiguration.class,
                    EagleOAuth2RestClientAutoConfiguration.class));

    private final WebApplicationContextRunner servletContextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    RestClientAutoConfiguration.class,
                    EagleRestClientAutoConfiguration.class,
                    OAuth2ClientAutoConfiguration.class,
                    EagleOAuth2RestClientAutoConfiguration.class));

    private final WebApplicationContextRunner registered = servletContextRunner.withPropertyValues(
            "spring.security.oauth2.client.provider.eagle-auth.token-uri=https://issuer.example/oauth2/token",
            "spring.security.oauth2.client.registration.auth-to-system.provider=eagle-auth",
            "spring.security.oauth2.client.registration.auth-to-system.client-id=auth",
            "spring.security.oauth2.client.registration.auth-to-system.authorization-grant-type=client_credentials");

    @Test
    @DisplayName("应注册 REST 客户端基础设施 Bean")
    void shouldRegisterRestClientInfrastructureBeans() {
        contextRunner.run(context -> assertThat(context)
                .doesNotHaveBean(EagleOAuth2RestServiceClientFactory.class)
                .hasSingleBean(HttpClientProperties.class)
                .hasSingleBean(EagleResponseErrorHandler.class)
                .hasSingleBean(EagleRestClientCustomizer.class)
                .hasSingleBean(HttpServiceProxyFactory.class)
                .hasSingleBean(EagleRestServiceClientFactory.class)
                .hasBean("loadBalancedRestClientBuilder")
                .hasBean("restClientBuilder")
                // PropagatingHeaders interceptor 仅在 servlet web 环境装配
                .doesNotHaveBean(PropagatingHeadersClientHttpRequestInterceptor.class));
    }

    @Test
    @DisplayName("Servlet 环境下应注册请求头透传拦截器")
    void shouldRegisterPropagatingHeadersInterceptorInServletEnvironment() {
        servletContextRunner.run(context -> assertThat(context)
                .hasSingleBean(PropagatingHeadersClientHttpRequestInterceptor.class)
                .hasSingleBean(EagleRestClientCustomizer.class));
    }

    @Test
    @DisplayName("显式的 client_credentials 注册应创建机器客户端并在创建代理时校验密钥")
    void shouldRequireSecretWhenCreatingMachineClient() {
        registered.run(context -> {
            var factory = context.getBean(EagleOAuth2RestServiceClientFactory.class);
            assertThatThrownBy(() -> factory.createLoadBalancedClient(QueryClient.class,
                    "system", "auth-to-system")).hasMessageContaining("Missing OAuth2 client secret");
        });
    }

    @Test
    @DisplayName("Boot 装配的普通和负载均衡 Builder 应隔离服务凭据")
    void shouldSendMachineTokenOnlyThroughExplicitlyRegisteredProxy() throws Exception {
        var instance = new DefaultServiceInstance("system-1", "system", "system.example", 8080, false);
        var loadBalancer = mock(LoadBalancerClient.class);
        when(loadBalancer.execute(eq("system"), any())).thenAnswer(call -> {
            LoadBalancerRequest<ClientHttpResponse> request = call.getArgument(1);
            return request.apply(instance);
        });
        when(loadBalancer.reconstructURI(eq(instance), any())).thenReturn(URI.create("http://system.example:8080/internal/query"));

        registered.withBean(LoadBalancerClient.class, () -> loadBalancer)
                .withBean(BuilderConsumer.class)
                .withConfiguration(AutoConfigurations.of(LoadBalancerAutoConfiguration.class))
                .withPropertyValues(
                        "spring.cloud.loadbalancer.retry.enabled=false",
                        "spring.security.oauth2.client.registration.auth-to-system.client-secret=fixture")
                .run(context -> {
                    var registration = context.getBean(ClientRegistrationRepository.class).findByRegistrationId("auth-to-system");
                    var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "cached",
                            Instant.now(), Instant.now().plusSeconds(600));
                    context.getBean(OAuth2AuthorizedClientService.class).saveAuthorizedClient(
                            new OAuth2AuthorizedClient(registration, "auth", token),
                            UsernamePasswordAuthenticationToken.unauthenticated("auth", null));

                    var consumer = context.getBean(BuilderConsumer.class);
                    var balanced = consumer.balanced();
                    var resources = MockRestServiceServer.bindTo(balanced).build();
                    resources.expect(requestTo("http://system.example:8080/internal/query"))
                            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer cached")).andRespond(withSuccess());
                    resources.expect(requestTo("http://system.example:8080/internal/query"))
                            .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION)).andRespond(withSuccess());
                    context.getBean(EagleOAuth2RestServiceClientFactory.class)
                            .createLoadBalancedClient(QueryClient.class, "system", "auth-to-system").query();
                    context.getBean(EagleRestServiceClientFactory.class)
                            .createLoadBalancedClient(QueryClient.class, "system").query();

                    var direct = consumer.unqualified();
                    var external = MockRestServiceServer.bindTo(direct).build();
                    external.expect(requestTo("https://external.example/internal/query"))
                            .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION)).andRespond(withSuccess());
                    direct.build().get().uri("https://external.example/internal/query").retrieve().toBodilessEntity();

                    resources.verify();
                    external.verify();
                });
    }

    record BuilderConsumer(RestClient.Builder unqualified, @LoadBalanced RestClient.Builder balanced) {}

    interface QueryClient {
        @GetExchange("/internal/query")
        void query();
    }

    @Test
    @DisplayName("应绑定超时时长和请求头属性")
    void shouldBindDurationAndHeaderProperties() {
        contextRunner
                .withPropertyValues(
                        "eagle.http-client.connect-timeout=3s",
                        "eagle.http-client.read-timeout=8s",
                        "eagle.http-client.propagated-headers[0]=Authorization",
                        "eagle.http-client.propagated-headers[1]=X-Tenant-Id",
                        "eagle.http-client.error-handler-enabled=false")
                .run(context -> {
                    HttpClientProperties properties = context.getBean(HttpClientProperties.class);

                    assertThat(properties.getConnectTimeout()).hasSeconds(3);
                    assertThat(properties.getReadTimeout()).hasSeconds(8);
                    assertThat(properties.getPropagatedHeaders())
                            .containsExactly("Authorization", "X-Tenant-Id");
                    assertThat(properties.isErrorHandlerEnabled()).isFalse();
                });
    }

    @Test
    @DisplayName("普通 Boot RestClient 默认将下游 409 转成 Eagle ConflictException")
    void shouldTranslateDownstreamErrorWhenClientUsesDefaultConfiguration() {
        contextRunner.run(context -> {
            RestClient.Builder builder = context.getBean(RestClient.Builder.class);
            MockRestServiceServer server = mockDownstreamConflict(builder);

            assertThatExceptionOfType(ConflictException.class)
                    .isThrownBy(() -> builder.build().get().uri(ORDERS_URL).retrieve().toBodilessEntity())
                    .satisfies(ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo(ExternalErrorCode.EXTERNAL_SERVICE_DETAIL);
                        assertThat(ex.getMessageArgs()).containsExactly("库存订单冲突");
                    });
            server.verify();
        });
    }

    @Test
    @DisplayName("关闭 Eagle 错误转换后普通 Boot RestClient 保留原生 HTTP 异常与响应体")
    void shouldKeepNativeHttpErrorWhenEagleErrorHandlerIsDisabled() {
        contextRunner.withPropertyValues("eagle.http-client.error-handler-enabled=false").run(context -> {
            RestClient.Builder builder = context.getBean(RestClient.Builder.class);
            MockRestServiceServer server = mockDownstreamConflict(builder);

            assertThatExceptionOfType(HttpClientErrorException.class)
                    .isThrownBy(() -> builder.build().get().uri(ORDERS_URL).retrieve().toBodilessEntity())
                    .satisfies(ex -> {
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                        assertThat(ex.getResponseBodyAsString()).isEqualTo(CONFLICT_BODY);
                    });
            server.verify();
        });
    }

    @Test
    @DisplayName("负载均衡器找不到实例抛出 IllegalStateException 时通过 loadBalancedRestClientBuilder 转为 ResourceAccessException")
    void shouldTranslateLoadBalancerNoInstancesExceptionOnLoadBalancedBuilder() {
        contextRunner
                .withConfiguration(AutoConfigurations.of(LoadBalancerAutoConfiguration.class))
                .withBean(LoadBalancerClient.class, () -> {
                    LoadBalancerClient lbClient = mock(LoadBalancerClient.class);
                    try {
                        when(lbClient.execute(eq("system"), any(LoadBalancerRequest.class)))
                                .thenThrow(new IllegalStateException("No instances available for system"));
                        when(lbClient.choose("system")).thenReturn(null);
                    } catch (Exception ignored) {
                    }
                    return lbClient;
                })
                .run(context -> {
                    RestClient.Builder builder = context.getBean("loadBalancedRestClientBuilder", RestClient.Builder.class);

                    assertThatExceptionOfType(ResourceAccessException.class)
                            .isThrownBy(() -> builder.clone().baseUrl("http://system").build()
                                    .get().uri("/internal/authorization/1").retrieve().toBodilessEntity())
                            .withMessageContaining("No instances available for system");
                });
    }

    private static MockRestServiceServer mockDownstreamConflict(RestClient.Builder builder) {
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(ORDERS_URL)).andRespond(withStatus(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_JSON).body(CONFLICT_BODY));
        return server;
    }
}
