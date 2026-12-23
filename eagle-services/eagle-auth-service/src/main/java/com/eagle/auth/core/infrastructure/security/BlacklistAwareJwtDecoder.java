package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.resource.server.config.RevocationAwareJwtDecoder;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import jakarta.annotation.PostConstruct;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.security.config.annotation.web.configuration.OAuth2AuthorizationServerConfiguration;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * 带黑名单校验的 {@link JwtDecoder}。
 *
 * <p>用 {@code @PostConstruct} 一次性构建 delegate；避免与 {@link JWKSource} Bean 产生循环依赖，
 * 同时省去原 double-checked locking 写法。
 *
 * @author sunshixiong
 */
@Primary
@Component
public class BlacklistAwareJwtDecoder implements RevocationAwareJwtDecoder {

    private final @Nullable JWKSource<SecurityContext> jwkSource;
    private final OnlineUserPort onlineUserPort;

    private @Nullable JwtDecoder delegate;

    @Autowired
    public BlacklistAwareJwtDecoder(JWKSource<SecurityContext> jwkSource,
                                    OnlineUserPort onlineUserPort) {
        this.jwkSource = jwkSource;
        this.onlineUserPort = onlineUserPort;
    }

    /**
     * 测试用构造器：允许直接注入 delegate，避免依赖 OAuth2AuthorizationServerConfiguration
     * 与真实 JWKSource。
     */
    BlacklistAwareJwtDecoder(OnlineUserPort onlineUserPort, JwtDecoder delegate) {
        this.jwkSource = null;
        this.onlineUserPort = onlineUserPort;
        this.delegate = delegate;
    }

    @PostConstruct
    void init() {
        if (this.delegate == null && this.jwkSource != null) {
            this.delegate = OAuth2AuthorizationServerConfiguration.jwtDecoder(jwkSource);
        }
    }

    @Override
    public Jwt decode(String token) throws JwtException {
        JwtDecoder activeDelegate = this.delegate;
        if (activeDelegate == null) {
            throw new IllegalStateException("BlacklistAwareJwtDecoder is not initialized");
        }
        Jwt jwt = activeDelegate.decode(token);
        String jti = jwt.getId();
        if (jti != null && jti.isBlank()) {
            throw new BadJwtException("Token jti must not be blank");
        }
        try {
            if (jti != null && onlineUserPort.isBlacklisted(jti)) {
                throw new BadJwtException("Token has been revoked");
            }
        } catch (com.eagle.common.exception.ServiceException ex) {
            throw new BadJwtException("Token revocation check unavailable", ex);
        }
        return jwt;
    }
}
