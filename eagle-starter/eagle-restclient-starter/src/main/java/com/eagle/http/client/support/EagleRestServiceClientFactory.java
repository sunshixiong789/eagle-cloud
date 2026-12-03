package com.eagle.http.client.support;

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
 * <p>适合在业务配置中创建声明式客户端：
 * <pre>{@code
 * @Bean
 * InventoryClient inventoryClient(EagleRestServiceClientFactory factory) {
 *     return factory.createLoadBalancedClient(InventoryClient.class, "eagle-inventory-service");
 * }
 * }</pre>
 *
 * @author eagle
 */
@NoArgsConstructor
public class EagleRestServiceClientFactory {

    private RestClient.Builder restClientBuilder = RestClient.builder();

    private RestClient.Builder loadBalancedRestClientBuilder = RestClient.builder();

    private @Nullable HttpServiceProxyFactory defaultProxyFactory;

    public EagleRestServiceClientFactory(RestClient.Builder restClientBuilder,
                                         RestClient.Builder loadBalancedRestClientBuilder,
                                         @Nullable HttpServiceProxyFactory defaultProxyFactory) {
        this.restClientBuilder = restClientBuilder;
        this.loadBalancedRestClientBuilder = loadBalancedRestClientBuilder;
        this.defaultProxyFactory = defaultProxyFactory;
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
        String baseUrl = serviceId.startsWith("http://") || serviceId.startsWith("https://")
                ? serviceId
                : "http://" + serviceId;
        RestClient.Builder builder = loadBalancedRestClientBuilder.clone().baseUrl(baseUrl);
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
