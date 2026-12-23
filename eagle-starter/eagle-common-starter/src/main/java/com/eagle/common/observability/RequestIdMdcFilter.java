package com.eagle.common.observability;

import com.eagle.common.dto.ErrorResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Request ID 解析 + MDC 注入过滤器（Servlet 环境）。
 *
 * <p>请求阶段：优先取上游传入的 {@code X-Request-Id} 头,无则生成 UUID;写入 MDC 供日志格式 / 异常处理器
 * （{@link ErrorResult#of}）自动消费,并将值回写响应头,前端可直接读取用于问题定位。
 *
 * <p>finally 阶段：从 MDC 移除,避免线程池下线程复用时上下文污染。
 *
 * <p>注册顺序 HIGHEST_PRECEDENCE：必须先于业务过滤器执行,确保后续过滤器 / Servlet 内部都能从 MDC
 * 取到 requestId(详见 EagleCommonAutoConfiguration.WebMvcConfiguration)。
 *
 * @author eagle
 */
@Slf4j
public class RequestIdMdcFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[a-zA-Z0-9._:-]{1,128}");

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String requestId = request.getHeader(REQUEST_ID_HEADER);
        if (requestId == null || !SAFE_REQUEST_ID.matcher(requestId).matches()) {
            // 兜底:直连业务服务或外部请求 ID 含非法字符/超长时，生成受控 UUID，防止污染日志或被下游内部端点拒绝
            requestId = UUID.randomUUID().toString();
        }
        try {
            MDC.put(ErrorResult.MDC_REQUEST_ID, requestId);
            response.setHeader(REQUEST_ID_HEADER, requestId);
            chain.doFilter(request, response);
        } finally {
            MDC.remove(ErrorResult.MDC_REQUEST_ID);
        }
    }
}
