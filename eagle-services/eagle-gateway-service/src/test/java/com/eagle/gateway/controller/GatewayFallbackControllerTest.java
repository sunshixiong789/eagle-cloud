package com.eagle.gateway.controller;

import com.eagle.common.dto.ErrorResult;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.HttpServerErrorException;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("GatewayFallbackController 熔断降级响应")
class GatewayFallbackControllerTest {

    private final GatewayFallbackController controller = new GatewayFallbackController();

    @Test
    @DisplayName("熔断打开 CallNotPermittedException 返回 503 且保留原始路径")
    void mapsCircuitBreakerOpenTo503() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/fallback/system");
        request.setAttribute(RequestDispatcher.FORWARD_REQUEST_URI, "/system/users");
        request.setAttribute(
                MvcUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR,
                CallNotPermittedException.createCallNotPermittedException(CircuitBreaker.ofDefaults("system-cb")));

        ResponseEntity<ErrorResult> response = controller.fallback("system", request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getPath()).isEqualTo("/system/users");
        assertThat(response.getBody().getMessage()).contains("熔断");
    }

    @Test
    @DisplayName("TimeoutException 返回 504")
    void mapsTimeoutTo504() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/fallback/auth");
        request.setAttribute(MvcUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR, new TimeoutException("read timeout"));

        ResponseEntity<ErrorResult> response = controller.fallback("auth", request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getPath()).isEqualTo("/fallback/auth");
    }

    @Test
    @DisplayName("ConnectException 与 503 HttpServerErrorException 返回 503")
    void mapsConnectAnd503ServerErrorTo503() {
        MockHttpServletRequest connectReq = new MockHttpServletRequest("POST", "/fallback/auth");
        connectReq.setAttribute(MvcUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR, new ConnectException("refused"));
        assertThat(controller.fallback("auth", connectReq).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        MockHttpServletRequest lbReq = new MockHttpServletRequest("GET", "/fallback/system");
        lbReq.setAttribute(
                MvcUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR,
                new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to find instance for system"));
        assertThat(controller.fallback("system", lbReq).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    @DisplayName("未知异常或空异常返回 502")
    void mapsUnknownExceptionTo502() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/fallback/system");
        ResponseEntity<ErrorResult> response = controller.fallback("system", request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    }
}
