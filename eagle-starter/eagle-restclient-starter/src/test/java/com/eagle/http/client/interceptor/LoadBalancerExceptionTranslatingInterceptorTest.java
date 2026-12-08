package com.eagle.http.client.interceptor;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * {@link LoadBalancerExceptionTranslatingInterceptor} 单元测试。
 */
@DisplayName("负载均衡无实例异常转换拦截器")
class LoadBalancerExceptionTranslatingInterceptorTest {

    private final LoadBalancerExceptionTranslatingInterceptor interceptor =
            new LoadBalancerExceptionTranslatingInterceptor();

    private final MockClientHttpRequest request =
            new MockClientHttpRequest(HttpMethod.GET, URI.create("http://auth/internal/accounts/count"));

    @Test
    @DisplayName("正常响应原样透传")
    void shouldPassThroughNormalResponse() throws IOException {
        var expected = new MockClientHttpResponse(new byte[0], HttpStatus.OK);
        ClientHttpRequestExecution execution = (req, body) -> expected;

        var actual = interceptor.intercept(request, new byte[0], execution);

        assertThat(actual).isSameAs(expected);
    }

    @Test
    @DisplayName("No instances available 抛出 IllegalStateException 时转换为 ResourceAccessException 并保留原因链")
    void shouldTranslateNoInstancesAvailableToResourceAccessException() {
        var root = new IllegalStateException("No instances available for auth");
        ClientHttpRequestExecution execution = (req, body) -> {
            throw root;
        };

        assertThatExceptionOfType(ResourceAccessException.class)
                .isThrownBy(() -> interceptor.intercept(request, new byte[0], execution))
                .withMessageContaining("No instances available for auth")
                .havingCause()
                .isInstanceOf(IOException.class)
                .withCause(root);
    }

    @Test
    @DisplayName("其他消息的 IllegalStateException 原样抛出不掩盖状态错误")
    void shouldRethrowUnrelatedIllegalStateException() {
        var other = new IllegalStateException("invalid state");
        ClientHttpRequestExecution execution = (req, body) -> {
            throw other;
        };

        assertThatIllegalStateException()
                .isThrownBy(() -> interceptor.intercept(request, new byte[0], execution))
                .isSameAs(other);
    }

    @Test
    @DisplayName("message 为 null 的 IllegalStateException 原样抛出")
    void shouldRethrowIllegalStateExceptionWithNullMessage() {
        var nullMsg = new IllegalStateException();
        ClientHttpRequestExecution execution = (req, body) -> {
            throw nullMsg;
        };

        assertThatIllegalStateException()
                .isThrownBy(() -> interceptor.intercept(request, new byte[0], execution))
                .isSameAs(nullMsg);
    }
}
