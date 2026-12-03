package com.eagle.common.loadbalancer;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClients;
import org.springframework.cloud.loadbalancer.config.LoadBalancerAutoConfiguration;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import reactor.core.publisher.Flux;

/**
 * 全链路灰度负载均衡自动配置。
 *
 * <p>当应用引入 Spring Cloud LoadBalancer（如 Gateway WebMVC 或 {@code eagle-restclient-starter}）时，
 * 自动为所有 {@code lb://} 与 {@code @LoadBalanced} 调用启用基于 {@code X-Eagle-Gray} 与 Consul
 * {@code metadata.gray} 的灰度实例路由。
 *
 * @author eagle
 */
@AutoConfiguration(before = LoadBalancerAutoConfiguration.class)
@ConditionalOnClass({LoadBalancerClientFactory.class, ServiceInstanceListSupplier.class, Flux.class})
@LoadBalancerClients(defaultConfiguration = GrayLoadBalancerClientConfiguration.class)
public class GrayLoadBalancerAutoConfiguration {
}
