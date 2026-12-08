package com.eagle.http.client.support;

import com.eagle.common.http.HttpClientProperties;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * 同步阻塞 HTTP Service Interface 代理工厂（基于 {@link RestClient}）。
 *
 * <p>微服务模式下通过 LoadBalancer 按服务名转发；单体模式下若目标 {@code serviceId}
 * 命中 {@link HttpClientProperties#isInProcessService(String)}，则自动走进程内直调。
 *
 * @author eagle
 */
@NoArgsConstructor
public class EagleRestServiceClientFactory {

    private RestClient.Builder restClientBuilder = RestClient.builder();

    private RestClient.Builder loadBalancedRestClientBuilder = RestClient.builder();

    private @Nullable HttpServiceProxyFactory defaultProxyFactory;

    private HttpClientProperties httpClientProperties = new HttpClientProperties();

    private RestClient.@Nullable Builder inProcessRestClientBuilder;

    public EagleRestServiceClientFactory(RestClient.Builder restClientBuilder,
                                         RestClient.Builder loadBalancedRestClientBuilder,
                                         @Nullable HttpServiceProxyFactory defaultProxyFactory) {
        this(restClientBuilder, loadBalancedRestClientBuilder, defaultProxyFactory, new HttpClientProperties(), null);
    }

    public EagleRestServiceClientFactory(RestClient.Builder restClientBuilder,
                                         RestClient.Builder loadBalancedRestClientBuilder,
                                         @Nullable HttpServiceProxyFactory defaultProxyFactory,
                                         HttpClientProperties httpClientProperties,
                                         RestClient.@Nullable Builder inProcessRestClientBuilder) {
        this.restClientBuilder = restClientBuilder;
        this.loadBalancedRestClientBuilder = loadBalancedRestClientBuilder;
        this.defaultProxyFactory = defaultProxyFactory;
        this.httpClientProperties = httpClientProperties;
        this.inProcessRestClientBuilder = inProcessRestClientBuilder;
    }

    /**
     * 判断指定服务名当前是否走进程内直调。
     *
     * @param serviceId 服务 ID
     * @return {@code true} 表示走进程内直调
     */
    public boolean isInProcessService(String serviceId) {
        return inProcessRestClientBuilder != null && httpClientProperties.isInProcessService(serviceId);
    }

    public <T> T createClient(Class<T> serviceType) {
        if (defaultProxyFactory != null) {
            return defaultProxyFactory.createClient(serviceType);
        }
        return createClient(serviceType, restClientBuilder.clone().build());
    }

    public <T> T createClient(Class<T> serviceType, String baseUrl) {
        Objects.requireNonNull(baseUrl, "baseUrl must not be null");
        RestClient restClient = restClientBuilder.clone().baseUrl(baseUrl).build();
        return createClient(serviceType, restClient);
    }

    public <T> T createLoadBalancedClient(Class<T> serviceType, String serviceId) {
        return createLoadBalancedClient(serviceType, serviceId, builder -> {});
    }

    <T> T createLoadBalancedClient(Class<T> serviceType, String serviceId, Consumer<RestClient.Builder> customize) {
        Objects.requireNonNull(serviceId, "serviceId must not be null");
        RestClient.Builder builder;
        if (isInProcessService(serviceId) && inProcessRestClientBuilder != null) {
            builder = inProcessRestClientBuilder.clone().baseUrl("http://localhost");
        } else {
            String baseUrl = serviceId.startsWith("http://") || serviceId.startsWith("https://")
                    ? serviceId
                    : "http://" + serviceId;
            builder = loadBalancedRestClientBuilder.clone().baseUrl(baseUrl);
        }
        customize.accept(builder);
        return createClient(serviceType, builder.build());
    }

    public <T> T createClient(Class<T> serviceType, RestClient restClient) {
        Objects.requireNonNull(serviceType, "serviceType must not be null");
        Objects.requireNonNull(restClient, "restClient must not be null");
        HttpServiceProxyFactory proxyFactory =
                HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient)).build();
        return proxyFactory.createClient(serviceType);
    }
}
