package com.eagle.http.client.interceptor;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.http.HttpClientProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link InternalTokenClientHttpRequestInterceptor} 单元测试。
 */
@DisplayName("InternalTokenClientHttpRequestInterceptor")
class InternalTokenClientHttpRequestInterceptorTest {

    @Test
    @DisplayName("访问 /internal/** 时自动注入 X-Internal-Token")
    void shouldInjectHeaderForInternalPath() throws Exception {
        HttpClientProperties props = new HttpClientProperties();
        props.setInternalToken("svc-secret");
        InternalTokenClientHttpRequestInterceptor interceptor =
                new InternalTokenClientHttpRequestInterceptor(props);

        MockClientHttpRequest request = new MockClientHttpRequest(
                HttpMethod.GET, URI.create("http://system/internal/authorization/1"));
        ClientHttpRequestExecution execution = (req, body) -> new MockClientHttpResponse(new byte[0], 200);

        try (ClientHttpResponse ignored = interceptor.intercept(request, new byte[0], execution)) {
            assertThat(request.getHeaders().getFirst(SecurityConstants.INTERNAL_TOKEN_HEADER))
                    .isEqualTo("svc-secret");
        }
    }

    @Test
    @DisplayName("非 /internal/** 路径或未配置 token 时不注入 X-Internal-Token")
    void shouldNotInjectHeaderForPublicPathOrBlankToken() throws Exception {
        HttpClientProperties props = new HttpClientProperties();
        props.setInternalToken("svc-secret");
        InternalTokenClientHttpRequestInterceptor interceptor =
                new InternalTokenClientHttpRequestInterceptor(props);

        MockClientHttpRequest publicRequest = new MockClientHttpRequest(
                HttpMethod.GET, URI.create("http://system/api/users/1"));
        ClientHttpRequestExecution execution = (req, body) -> new MockClientHttpResponse(new byte[0], 200);
        try (ClientHttpResponse ignored = interceptor.intercept(publicRequest, new byte[0], execution)) {
            assertThat(publicRequest.getHeaders().containsHeader(SecurityConstants.INTERNAL_TOKEN_HEADER))
                    .isFalse();
        }

        HttpClientProperties blankProps = new HttpClientProperties();
        InternalTokenClientHttpRequestInterceptor noopInterceptor =
                new InternalTokenClientHttpRequestInterceptor(blankProps);
        MockClientHttpRequest internalRequest = new MockClientHttpRequest(
                HttpMethod.GET, URI.create("http://system/internal/users/1"));
        try (ClientHttpResponse ignored = noopInterceptor.intercept(internalRequest, new byte[0], execution)) {
            assertThat(internalRequest.getHeaders().containsHeader(SecurityConstants.INTERNAL_TOKEN_HEADER))
                    .isFalse();
        }
    }
}
