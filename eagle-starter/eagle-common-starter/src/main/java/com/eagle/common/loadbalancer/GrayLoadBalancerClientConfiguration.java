package com.eagle.common.loadbalancer;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * LoadBalancer 子上下文配置：为每个下游服务挂载 {@link GrayRoutingServiceInstanceListSupplier}。
 *
 * <p>注意：此类故意不加 {@code @Configuration}，仅由 {@link GrayLoadBalancerAutoConfiguration}
 * 通过 {@code @LoadBalancerClients(defaultConfiguration = ...)} 在每个服务子上下文内按需实例化。
 *
 * @author eagle
 */
public class GrayLoadBalancerClientConfiguration {

    @Bean
    @ConditionalOnBean(DiscoveryClient.class)
    @ConditionalOnMissingBean
    public ServiceInstanceListSupplier grayRoutingServiceInstanceListSupplier(ConfigurableApplicationContext context) {
        return ServiceInstanceListSupplier.builder()
                .withBlockingDiscoveryClient()
                .withCaching()
                .with((ctx, delegate) -> new GrayRoutingServiceInstanceListSupplier(delegate))
                .build(context);
    }
}
