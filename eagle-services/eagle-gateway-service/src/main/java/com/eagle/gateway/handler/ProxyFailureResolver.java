package com.eagle.gateway.handler;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.jspecify.annotations.Nullable;
import org.springframework.cloud.gateway.server.mvc.filter.RetryFilterFunctions;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.TimeoutException;

/**
 * 网关代理故障状态码与中文提示映射工具。
 *
 * <p>供 {@link GatewayExceptionHandler} 与熔断降级控制器共用，保证两条路径返回的 HTTP 状态码与提示语义一致。
 *
 * @author eagle
 */
public final class ProxyFailureResolver {

    private static final int MAX_CAUSE_DEPTH = 32;

    private ProxyFailureResolver() {
    }

    /**
     * 根据异常链解析对应的网关错误 HTTP 状态码。
     *
     * @param ex 异常实例，可为 {@code null}
     * @return 映射后的 HTTP 状态码（502 / 503 / 504）
     */
    public static HttpStatus resolveStatus(@Nullable Throwable ex) {
        if (ex == null) {
            return HttpStatus.BAD_GATEWAY;
        }
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable cursor = ex;
        int depth = 0;
        while (cursor != null && depth++ < MAX_CAUSE_DEPTH && visited.add(cursor)) {
            if (cursor instanceof CallNotPermittedException) {
                return HttpStatus.SERVICE_UNAVAILABLE;
            }
            if (cursor instanceof TimeoutException
                    || cursor instanceof SocketTimeoutException
                    || cursor instanceof HttpTimeoutException) {
                return HttpStatus.GATEWAY_TIMEOUT;
            }
            if (cursor instanceof ConnectException) {
                return HttpStatus.SERVICE_UNAVAILABLE;
            }
            if (cursor instanceof HttpServerErrorException serverError) {
                return mapServerStatus(serverError.getStatusCode().value());
            }
            if (cursor instanceof RetryFilterFunctions.RetryException retryException) {
                return mapServerStatus(retryException.getResponse().statusCode().value());
            }
            if (cursor instanceof RestClientResponseException) {
                return HttpStatus.BAD_GATEWAY;
            }
            if (cursor instanceof IOException && cursor.getCause() == null) {
                return HttpStatus.BAD_GATEWAY;
            }
            cursor = cursor.getCause();
        }
        return HttpStatus.BAD_GATEWAY;
    }

    /**
     * 根据状态码与异常链生成对外中文错误描述。
     *
     * @param status HTTP 状态码
     * @param ex     原始异常，可为 {@code null}
     * @return 中文提示文案
     */
    public static String resolveMessage(HttpStatus status, @Nullable Throwable ex) {
        if (status == HttpStatus.SERVICE_UNAVAILABLE && hasCause(ex, CallNotPermittedException.class)) {
            return "服务熔断保护中，请稍后重试";
        }
        return switch (status.value()) {
            case 502 -> "上游服务异常中断";
            case 503 -> "服务暂时不可用，请稍后重试";
            case 504 -> "上游服务响应超时";
            default -> "服务器内部错误";
        };
    }

    private static boolean hasCause(@Nullable Throwable ex, Class<? extends Throwable> type) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable cursor = ex;
        int depth = 0;
        while (cursor != null && depth++ < MAX_CAUSE_DEPTH && visited.add(cursor)) {
            if (type.isInstance(cursor)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static HttpStatus mapServerStatus(int code) {
        if (code == HttpStatus.SERVICE_UNAVAILABLE.value()) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        if (code == HttpStatus.GATEWAY_TIMEOUT.value()) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        return HttpStatus.BAD_GATEWAY;
    }
}
