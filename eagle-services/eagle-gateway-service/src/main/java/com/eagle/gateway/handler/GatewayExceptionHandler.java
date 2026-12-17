package com.eagle.gateway.handler;

import com.eagle.common.dto.ErrorResult;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;

/**
 * 网关下游代理基础设施异常处理器（Servlet）。
 *
 * <p>{@code @Order(Ordered.HIGHEST_PRECEDENCE)} 确保排在 {@code common-starter} 的
 * {@code GlobalExceptionHandler} 之前，把下游无实例（{@link HttpServerErrorException} 503）、
 * 熔断拒放、超时、拒绝连接与连接中断准确映射为 504 / 503 / 502。
 *
 * @author eagle
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class GatewayExceptionHandler {

    @ExceptionHandler({
            ResourceAccessException.class,
            HttpServerErrorException.class,
            RestClientResponseException.class,
            UncheckedIOException.class,
            CallNotPermittedException.class,
            ConnectException.class,
            SocketTimeoutException.class,
            HttpTimeoutException.class,
            TimeoutException.class
    })
    public ResponseEntity<ErrorResult> handleProxyFailure(Exception ex, HttpServletRequest request) {
        HttpStatus status = resolveStatus(ex);
        String path = request.getRequestURI();
        String message = ProxyFailureResolver.resolveMessage(status, ex);
        log.error("Gateway proxy error [{} {}]: {}", status.value(), path, ex.getMessage(), ex);
        ErrorResult body = ErrorResult.of(status, message, path);
        return ResponseEntity.status(status).body(body);
    }

    HttpStatus resolveStatus(Throwable ex) {
        return ProxyFailureResolver.resolveStatus(ex);
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResult> uploadTooLarge(HttpServletRequest request) {
        var status = HttpStatus.valueOf(413);
        return ResponseEntity.status(status).body(ErrorResult.of(status, "文件大小超过限制", 40003, request.getRequestURI()));
    }
}
