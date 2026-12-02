package com.eagle.gateway.handler;

import com.eagle.common.dto.ErrorResult;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;

/**
 * 网关下游代理基础设施异常处理器（Servlet）。
 *
 * <p>{@code @Order(Ordered.HIGHEST_PRECEDENCE)} 确保排在 {@code common-starter} 的
 * {@code GlobalExceptionHandler} 之前，把下游超时、拒绝连接与连接中断准确映射为 504 / 503 / 502。
 *
 * @author eagle
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class GatewayExceptionHandler {

    @ExceptionHandler({
            ResourceAccessException.class,
            ConnectException.class,
            SocketTimeoutException.class,
            HttpTimeoutException.class,
            TimeoutException.class
    })
    public ResponseEntity<ErrorResult> handleProxyFailure(Exception ex, HttpServletRequest request) {
        HttpStatus status = resolveStatus(ex);
        String path = request.getRequestURI();
        log.error("Gateway proxy error [{} {}]: {}", status.value(), path, ex.getMessage(), ex);
        ErrorResult body = ErrorResult.of(status, resolveMessage(status), path);
        return ResponseEntity.status(status).body(body);
    }

    HttpStatus resolveStatus(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof TimeoutException
                    || cursor instanceof SocketTimeoutException
                    || cursor instanceof HttpTimeoutException) {
                return HttpStatus.GATEWAY_TIMEOUT;
            }
            if (cursor instanceof ConnectException) {
                return HttpStatus.SERVICE_UNAVAILABLE;
            }
            if (cursor instanceof IOException && cursor.getCause() == null) {
                return HttpStatus.BAD_GATEWAY;
            }
            cursor = cursor.getCause();
        }
        return HttpStatus.BAD_GATEWAY;
    }

    private String resolveMessage(HttpStatus status) {
        return switch (status.value()) {
            case 502 -> "上游服务异常中断";
            case 503 -> "服务暂时不可用，请稍后重试";
            case 504 -> "上游服务响应超时";
            default -> "服务器内部错误";
        };
    }
}
