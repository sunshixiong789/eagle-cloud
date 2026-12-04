package com.eagle.auth.core.domain.port;

import org.jspecify.annotations.Nullable;

/**
 * 请求客户端上下文读取端口。
 *
 * <p>隔离应用层对 Web 过滤器与 ThreadLocal 请求持有器的直接依赖，提供当前请求的客户端信息访问。
 *
 * @author sunshixiong
 */
public interface ClientContextPort {

    /**
     * 获取当前请求线程关联的客户端 IP。
     *
     * @return 客户端 IP；非 HTTP 请求上下文或未解析到时返回 {@code null}
     */
    @Nullable
    String currentClientIp();
}
