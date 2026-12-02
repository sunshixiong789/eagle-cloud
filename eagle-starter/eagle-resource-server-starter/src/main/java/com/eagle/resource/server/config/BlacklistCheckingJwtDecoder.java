package com.eagle.resource.server.config;

import com.eagle.resource.server.properties.ResourceServerProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.util.StringUtils;

/**
 * 带 Redis 撤销黑名单校验的 {@link JwtDecoder} 装饰器。
 *
 * <p>先委托底层 {@link JwtDecoder} 校验签名与有效期，再按 {@code jti} 检查黑名单 Key。
 *
 * @author eagle
 */
@Slf4j
public class BlacklistCheckingJwtDecoder implements RevocationAwareJwtDecoder {

    private final JwtDecoder delegate;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ResourceServerProperties.TokenBlacklist properties;

    public BlacklistCheckingJwtDecoder(
            JwtDecoder delegate,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ResourceServerProperties.TokenBlacklist properties) {
        this.delegate = delegate;
        this.redisTemplateProvider = redisTemplateProvider;
        this.properties = properties;
    }

    @Override
    public Jwt decode(String token) throws JwtException {
        Jwt jwt = delegate.decode(token);
        String jti = jwt.getId();
        if (!StringUtils.hasText(jti)) {
            return jwt;
        }
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate == null) {
            return jwt;
        }
        String key = properties.getKeyPrefix() + jti;
        boolean blacklisted;
        try {
            blacklisted = Boolean.TRUE.equals(redisTemplate.hasKey(key));
        } catch (RuntimeException ex) {
            if (properties.isFailOpen()) {
                log.warn("Token blacklist check failed (fail-open), jti={}", jti, ex);
                return jwt;
            }
            throw new BadJwtException("Token revocation check unavailable", ex);
        }
        if (blacklisted) {
            throw new BadJwtException("Token has been revoked");
        }
        return jwt;
    }
}
