package com.eagle.resource.server.config;

import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * 标记接口：表示 {@link JwtDecoder} 已内置 Token 撤销黑名单校验，避免被重复包装。
 *
 * @author eagle
 */
public interface RevocationAwareJwtDecoder extends JwtDecoder {
}
