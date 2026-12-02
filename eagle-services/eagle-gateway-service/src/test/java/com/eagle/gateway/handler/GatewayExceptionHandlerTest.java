package com.eagle.gateway.handler;

import com.eagle.common.dto.ErrorResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;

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
    @DisplayName("普通 IOException 返回 502")
    void shouldMapIoExceptionTo502() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/dict");
        ResourceAccessException ex = new ResourceAccessException("broken pipe", new IOException("premature close"));

        ResponseEntity<ErrorResult> response = handler.handleProxyFailure(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(502);
    }
}
