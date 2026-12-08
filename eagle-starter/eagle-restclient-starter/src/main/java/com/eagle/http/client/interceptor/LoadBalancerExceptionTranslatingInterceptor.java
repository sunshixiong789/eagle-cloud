package com.eagle.http.client.interceptor;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;

/**
 * 负载均衡无可用实例异常转换拦截器。
 *
 * <p>Spring Cloud LoadBalancer 的 {@code BlockingLoadBalancerClient} 在服务未注册或全部下线时
 * 会直接抛出 {@link IllegalStateException}（{@code "No instances available for ..."}），
 * 而非 {@link org.springframework.web.client.RestClientException}。将该场景统一包装为
 * {@link ResourceAccessException}，使业务域熔断降级适配器与 Resilience4j 故障判定能一视同仁地识别。
 * 其他 {@link IllegalStateException} 原样重抛，避免掩盖编程状态错误。
 *
 * @author eagle
 */
public class LoadBalancerExceptionTranslatingInterceptor implements ClientHttpRequestInterceptor {

    private static final String NO_INSTANCES_PREFIX = "No instances available";

    @Override
    public ClientHttpResponse intercept(HttpRequest request,
                                        byte[] body,
                                        ClientHttpRequestExecution execution) throws IOException {
        try {
            return execution.execute(request, body);
        } catch (IllegalStateException ex) {
            String message = ex.getMessage();
            if (message != null && message.startsWith(NO_INSTANCES_PREFIX)) {
                throw new ResourceAccessException(
                        "LoadBalancer failed for %s %s: %s".formatted(request.getMethod(), request.getURI(), message),
                        new IOException(message, ex));
            }
            throw ex;
        }
    }
}
