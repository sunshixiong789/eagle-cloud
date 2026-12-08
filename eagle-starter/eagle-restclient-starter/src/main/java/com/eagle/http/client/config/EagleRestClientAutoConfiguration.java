package com.eagle.http.client.config;

import com.eagle.common.http.HttpClientProperties;
import com.eagle.http.client.error.EagleResponseErrorHandler;
import com.eagle.http.client.interceptor.LoadBalancerExceptionTranslatingInterceptor;
import com.eagle.http.client.interceptor.PropagatingHeadersClientHttpRequestInterceptor;
import com.eagle.http.client.support.EagleRestClientCustomizer;
import com.eagle.http.client.support.EagleRestServiceClientFactory;
import com.eagle.http.client.support.InProcessClientHttpRequestFactory;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientBuilderConfigurer;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Eagle RestClient 同步 HTTP 客户端自动配置。
 *
 * <p>提供：
 * <ul>
 *   <li>统一错误转换 {@link EagleResponseErrorHandler}</li>
 *   <li>入站 Header 与压测标记透传拦截器</li>
 *   <li>{@link RestClient.Builder} 与 LoadBalancer 版本</li>
 *   <li>声明式接口工厂 {@link EagleRestServiceClientFactory}</li>
 * </ul>
 *
 * @author eagle
 */
@AutoConfiguration(after = RestClientAutoConfiguration.class)
@ConditionalOnClass(RestClient.class)
@EnableConfigurationProperties(HttpClientProperties.class)
public class EagleRestClientAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public EagleResponseErrorHandler eagleResponseErrorHandler(ObjectProvider<ObjectMapper> objectMapperProvider) {
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        return new EagleResponseErrorHandler(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public EagleRestClientCustomizer eagleRestClientCustomizer(
            HttpClientProperties properties,
            ObjectProvider<PropagatingHeadersClientHttpRequestInterceptor> propagatingHeadersInterceptor,
            EagleResponseErrorHandler errorHandler) {
        return new EagleRestClientCustomizer(properties, propagatingHeadersInterceptor.stream().toList(), errorHandler);
    }

    @Bean
    @ConditionalOnMissingBean
    public HttpServiceProxyFactory eagleHttpServiceProxyFactory(RestClient.Builder restClientBuilder) {
        RestClient restClient = restClientBuilder.clone().build();
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient)).build();
    }

    @Bean
    @ConditionalOnMissingBean
    public EagleRestServiceClientFactory eagleRestServiceClientFactory(
            RestClient.Builder restClientBuilder,
            ObjectProvider<HttpServiceProxyFactory> proxyFactory,
            @Qualifier("loadBalancedRestClientBuilder")
            ObjectProvider<RestClient.Builder> loadBalancedRestClientBuilder,
            ObjectProvider<HttpClientProperties> httpClientProperties,
            @Qualifier("inProcessRestClientBuilder")
            ObjectProvider<RestClient.Builder> inProcessRestClientBuilder) {
        return new EagleRestServiceClientFactory(
                restClientBuilder,
                loadBalancedRestClientBuilder.getIfAvailable(() -> restClientBuilder),
                proxyFactory.getIfAvailable(),
                httpClientProperties.getIfAvailable(HttpClientProperties::new),
                inProcessRestClientBuilder.getIfAvailable());
    }

    /**
     * 入站 Header 透传拦截器：依赖 {@link HttpServletRequest}，仅在 servlet web 环境注册。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(HttpServletRequest.class)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class ServletPropagationConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public PropagatingHeadersClientHttpRequestInterceptor propagatingHeadersClientHttpRequestInterceptor(
                HttpClientProperties properties) {
            return new PropagatingHeadersClientHttpRequestInterceptor(properties);
        }
    }

    /**
     * 进程内 {@link DispatcherServlet} 直调支持：仅在 Servlet WebMVC 环境装配，
     * 由 {@code eagle.http-client.in-process-all} 或 {@code eagle.http-client.in-process-services} 控制路由。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({DispatcherServlet.class, HttpServletRequest.class})
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class InProcessConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public InProcessClientHttpRequestFactory inProcessClientHttpRequestFactory(
                ObjectProvider<DispatcherServlet> dispatcherServletProvider) {
            return new InProcessClientHttpRequestFactory(dispatcherServletProvider);
        }

        @Bean(name = "inProcessRestClientBuilder", defaultCandidate = false)
        @ConditionalOnMissingBean(name = "inProcessRestClientBuilder")
        public RestClient.Builder inProcessRestClientBuilder(
                RestClientBuilderConfigurer configurer,
                InProcessClientHttpRequestFactory requestFactory) {
            return configurer.configure(RestClient.builder()).requestFactory(requestFactory);
        }
    }

    /**
     * 为服务发现调用提供专用 {@link RestClient.Builder}。
     */
    @Slf4j
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(LoadBalanced.class)
    static class LoadBalancerConfiguration {

        @Bean(name = "loadBalancedRestClientBuilder", defaultCandidate = false)
        @LoadBalanced
        @ConditionalOnMissingBean(name = "loadBalancedRestClientBuilder")
        public RestClient.Builder loadBalancedRestClientBuilder(RestClientBuilderConfigurer configurer) {
            log.info("Eagle load-balanced RestClient.Builder enabled");
            return configurer.configure(RestClient.builder())
                    .requestInterceptor(new LoadBalancerExceptionTranslatingInterceptor());
        }
    }
}
