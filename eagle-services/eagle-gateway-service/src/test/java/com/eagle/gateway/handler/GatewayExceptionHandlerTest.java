package com.eagle.gateway.handler;

import com.eagle.common.dto.ErrorResult;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("GatewayExceptionHandler 状态码映射")
class GatewayExceptionHandlerTest {

    private final GatewayExceptionHandler handler = new GatewayExceptionHandler();

    @Test
    @DisplayName("SocketTimeoutException 包装为 ResourceAccessException 时返回 504")
    void shouldMapTimeoutTo504() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
        ResourceAccessException ex = new ResourceAccessException("read timeout", new SocketTimeoutException("timed out"));

        ResponseEntity<ErrorResult> response = handler.handleProxyFailure(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(504);
        assertThat(response.getBody().getPath()).isEqualTo("/system/users");
    }

    @Test
    @DisplayName("ConnectException 返回 503")
    void shouldMapConnectExceptionTo503() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth/login");
        ResourceAccessException ex = new ResourceAccessException("refused", new ConnectException("Connection refused"));

        ResponseEntity<ErrorResult> response = handler.handleProxyFailure(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(503);
    }

    @Test
    @DisplayName("普通 IOException 与 UncheckedIOException 返回 502")
    void shouldMapIoExceptionTo502() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/dict");
        ResourceAccessException ex = new ResourceAccessException("broken pipe", new IOException("premature close"));

        ResponseEntity<ErrorResult> response = handler.handleProxyFailure(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(502);

        UncheckedIOException unchecked = new UncheckedIOException(new IOException("reset"));
        assertThat(handler.handleProxyFailure(unchecked, request).getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    @Test
    @DisplayName("LoadBalancer 无实例 HttpServerErrorException(503/504/500) 准确映射")
    void shouldMapHttpServerErrorException() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");

        assertThat(handler.handleProxyFailure(
                new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to find instance"), request)
                .getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(handler.handleProxyFailure(
                new HttpServerErrorException(HttpStatus.GATEWAY_TIMEOUT, "timeout"), request)
                .getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(handler.handleProxyFailure(
                new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR, "err"), request)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    @Test
    @DisplayName("RestClientResponseException 返回 502，CallNotPermittedException 返回 503")
    void shouldMapRestClientErrorAndCircuitBreakerOpen() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v3/api-docs/system");
        RestClientResponseException clientEx = new RestClientResponseException(
                "downstream error", HttpStatus.INTERNAL_SERVER_ERROR.value(), "ISE",
                HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);

        assertThat(handler.handleProxyFailure(clientEx, request).getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);

        CallNotPermittedException cbEx = CallNotPermittedException.createCallNotPermittedException(
                CircuitBreaker.ofDefaults("system-cb"));
        ResponseEntity<ErrorResult> cbResponse = handler.handleProxyFailure(cbEx, request);
        assertThat(cbResponse.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(cbResponse.getBody()).isNotNull();
        assertThat(cbResponse.getBody().getMessage()).contains("熔断");
    }
}
