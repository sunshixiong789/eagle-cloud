package com.eagle.gateway.controller;

import com.eagle.common.dto.ErrorResult;
import com.eagle.gateway.handler.ProxyFailureResolver;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 网关路由熔断降级统一响应控制器。
 *
 * <p>当路由配置了 {@code CircuitBreaker} 的 {@code fallbackPath=/fallback/{service}} 时，
 * SCG WebMVC 将异常通过 {@code RequestDispatcher.forward} 转交此处，输出统一的 {@link ErrorResult} JSON。
 *
 * @author eagle
 */
@Slf4j
@RestController
public class GatewayFallbackController {

    /**
     * 处理各下游服务的熔断或上游失败转发请求。
     *
     * @param service 路由目标服务标识
     * @param request 当前 HTTP 请求
     * @return 统一错误响应
     */
    @RequestMapping("/fallback/{service}")
    public ResponseEntity<ErrorResult> fallback(@PathVariable String service, HttpServletRequest request) {
        Object attr = request.getAttribute(MvcUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR);
        Throwable ex = attr instanceof Throwable t ? t : null;

        Object forwardUri = request.getAttribute(RequestDispatcher.FORWARD_REQUEST_URI);
        String originalPath = forwardUri instanceof String uri && !uri.isBlank()
                ? uri
                : request.getRequestURI();

        HttpStatus status = ProxyFailureResolver.resolveStatus(ex);
        String message = ProxyFailureResolver.resolveMessage(status, ex);
        log.warn("Gateway circuit breaker fallback [service={}, status={}, path={}]: {}",
                service, status.value(), originalPath, ex != null ? ex.getMessage() : "unknown");
        return ResponseEntity.status(status).body(ErrorResult.of(status, message, originalPath));
    }
}
