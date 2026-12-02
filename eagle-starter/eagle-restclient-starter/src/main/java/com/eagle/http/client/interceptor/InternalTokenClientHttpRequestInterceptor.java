package com.eagle.http.client.interceptor;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.http.HttpClientProperties;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.StringUtils;

import java.io.IOException;

/**
 * RestClient 请求拦截器：在访问下游 {@code /internal/**} 内部端点时附带服务间共享令牌。
 *
 * @author eagle
 */
public class InternalTokenClientHttpRequestInterceptor implements ClientHttpRequestInterceptor {

    private final String internalToken;

    public InternalTokenClientHttpRequestInterceptor(HttpClientProperties properties) {
        this.internalToken = properties.getInternalToken() == null ? "" : properties.getInternalToken().trim();
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        if (StringUtils.hasText(internalToken) && isInternalPath(request.getURI().getPath())) {
            request.getHeaders().set(SecurityConstants.INTERNAL_TOKEN_HEADER, internalToken);
        }
        return execution.execute(request, body);
    }

    private static boolean isInternalPath(String path) {
        if (path == null) {
            return false;
        }
        return path.startsWith("/internal/") || "/internal".equals(path) || path.contains("/internal/");
    }
}
