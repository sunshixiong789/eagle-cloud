package com.eagle.http.client.interceptor;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.pressuretest.PressureTestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * {@link PropagatingHeadersClientHttpRequestInterceptor} 单元测试。
 *
 * @author eagle
 */
class PropagatingHeadersClientHttpRequestInterceptorTest {

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        PressureTestContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("应透传认证、语言和压测请求头")
    void shouldPropagateAuthLanguageAndPressureTestHeaders() {
        MockHttpServletRequest inbound = new MockHttpServletRequest();
        inbound.addHeader("Authorization", "Bearer token");
        inbound.addHeader("Accept-Language", "zh-CN");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));
        PressureTestContext.mark();

        RestClient.Builder builder = RestClient.builder()
                .requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("/downstream"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer token"))
                .andExpect(header("Accept-Language", "zh-CN"))
                .andExpect(header("X-Eagle-Gray", "true"))
                .andRespond(withSuccess());

        builder.build().get().uri("/downstream").retrieve().toBodilessEntity();

        server.verify();
    }

    @Test
    @DisplayName("应透传任意灰度标签（如 canary）到 X-Eagle-Gray 请求头")
    void shouldPropagateArbitraryGrayTag() {
        PressureTestContext.setGrayTag("canary");

        RestClient.Builder builder = RestClient.builder()
                .requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("/downstream"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Eagle-Gray", "canary"))
                .andRespond(withSuccess());

        builder.build().get().uri("/downstream").retrieve().toBodilessEntity();

        server.verify();
    }

    @Test
    @DisplayName("已认证的入站机器令牌不可经普通代理透传")
    void shouldSuppressIncomingServiceBearerWhenProxyingWithOrdinaryClient() {
        var incomingJwt = Jwt.withTokenValue("machine").header("alg", "RS256").subject("system-to-auth")
                .claim(SecurityConstants.TOKEN_USE, SecurityConstants.SERVICE_TOKEN).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationConverter().convert(incomingJwt));
        var inbound = new MockHttpServletRequest();
        inbound.addHeader("Authorization", "Bearer machine");
        inbound.addHeader("X-Request-Id", "trace-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));

        var builder = RestClient.builder().requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor());
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://external.example/internal/query"))
                .andExpect(headerDoesNotExist("Authorization"))
                .andExpect(header("X-Request-Id", "trace-1")).andRespond(withSuccess());

        builder.build().get().uri("https://external.example/internal/query").retrieve().toBodilessEntity();

        server.verify();
    }
}
