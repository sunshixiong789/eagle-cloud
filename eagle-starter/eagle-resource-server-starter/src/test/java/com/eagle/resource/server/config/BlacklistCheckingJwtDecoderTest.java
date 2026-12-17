package com.eagle.resource.server.config;

import com.eagle.resource.server.properties.ResourceServerProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link BlacklistCheckingJwtDecoder} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("BlacklistCheckingJwtDecoder")
class BlacklistCheckingJwtDecoderTest {

    @Mock
    private JwtDecoder delegate;

    @Mock
    private ObjectProvider<StringRedisTemplate> redisTemplateProvider;

    @Mock
    private StringRedisTemplate redisTemplate;

    private ResourceServerProperties.TokenBlacklist properties;
    private BlacklistCheckingJwtDecoder decoder;

    @BeforeEach
    void setUp() {
        properties = new ResourceServerProperties.TokenBlacklist();
        decoder = new BlacklistCheckingJwtDecoder(delegate, redisTemplateProvider, properties);
    }

    private Jwt jwtWithId(String jti) {
        Jwt.Builder builder = Jwt.withTokenValue("raw-token")
                .header("alg", "RS256")
                .claim("sub", "alice")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300));
        if (jti != null) {
            builder.jti(jti);
        }
        return builder.build();
    }

    @Test
    @DisplayName("未命中黑名单时正常返回 JWT")
    void shouldReturnJwtWhenNotBlacklisted() {
        Jwt jwt = jwtWithId("jti-ok");
        when(delegate.decode("raw-token")).thenReturn(jwt);
        when(redisTemplateProvider.getIfAvailable()).thenReturn(redisTemplate);
        when(redisTemplate.hasKey("token:blacklist:jti-ok")).thenReturn(Boolean.FALSE);

        assertThat(decoder.decode("raw-token")).isSameAs(jwt);
    }

    @Test
    @DisplayName("命中黑名单时抛出 BadJwtException")
    void shouldThrowWhenBlacklisted() {
        Jwt jwt = jwtWithId("jti-revoked");
        when(delegate.decode("raw-token")).thenReturn(jwt);
        when(redisTemplateProvider.getIfAvailable()).thenReturn(redisTemplate);
        when(redisTemplate.hasKey("token:blacklist:jti-revoked")).thenReturn(Boolean.TRUE);

        assertThatThrownBy(() -> decoder.decode("raw-token"))
                .isInstanceOf(BadJwtException.class)
                .hasMessageContaining("revoked");
    }

    @Test
    @DisplayName("JWT 缺少 jti 时直接放行且不访问 Redis")
    void shouldSkipRedisWhenJtiMissing() {
        Jwt jwt = jwtWithId(null);
        when(delegate.decode("raw-token")).thenReturn(jwt);

        assertThat(decoder.decode("raw-token")).isSameAs(jwt);
        verifyNoInteractions(redisTemplateProvider, redisTemplate);
    }

    @Test
    @DisplayName("Redis 异常且 failOpen=true 时告警放行")
    void shouldAllowWhenRedisFailsAndFailOpen() {
        properties.setFailOpen(true);
        Jwt jwt = jwtWithId("jti-err");
        when(delegate.decode("raw-token")).thenReturn(jwt);
        when(redisTemplateProvider.getIfAvailable()).thenReturn(redisTemplate);
        when(redisTemplate.hasKey("token:blacklist:jti-err"))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThat(decoder.decode("raw-token")).isSameAs(jwt);
    }

    @Test
    @DisplayName("Redis 异常且 failOpen=false 时拒绝访问")
    void shouldRejectWhenRedisFailsAndFailClosed() {
        properties.setFailOpen(false);
        Jwt jwt = jwtWithId("jti-err");
        when(delegate.decode("raw-token")).thenReturn(jwt);
        when(redisTemplateProvider.getIfAvailable()).thenReturn(redisTemplate);
        when(redisTemplate.hasKey("token:blacklist:jti-err"))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThatThrownBy(() -> decoder.decode("raw-token"))
                .isInstanceOf(BadJwtException.class)
                .hasMessageContaining("unavailable");
    }

    @Test
    @DisplayName("生产拒绝缺少标识、撤销存储或确定查询结果的令牌")
    void shouldRejectWhenFailClosedAndVerificationIncomplete() {
        properties.setFailOpen(false);
        when(delegate.decode("missing")).thenReturn(jwtWithId(null));
        assertThatThrownBy(() -> decoder.decode("missing")).isInstanceOf(BadJwtException.class);
        when(delegate.decode("subject")).thenReturn(jwtWithId("probe"));
        assertThatThrownBy(() -> decoder.decode("subject")).isInstanceOf(BadJwtException.class);
        when(redisTemplateProvider.getIfAvailable()).thenReturn(redisTemplate);
        when(redisTemplate.hasKey("token:blacklist:probe")).thenReturn(null);
        assertThatThrownBy(() -> decoder.decode("subject")).isInstanceOf(BadJwtException.class);
    }

    @Test
    @DisplayName("兼容模式显式放行缺失校验组件与未知结果，严格模式仍拒绝")
    void shouldUseConfiguredPolicyWhenRedisCheckHasNoResult() {
        var jwt = jwtWithId("fixture");
        when(delegate.decode("fixture")).thenReturn(jwt);
        when(redisTemplateProvider.getIfAvailable()).thenReturn(null, redisTemplate);
        when(redisTemplate.hasKey("token:blacklist:fixture")).thenReturn(null);
        properties.setFailOpen(true);
        assertThat(decoder.decode("fixture")).isSameAs(jwt);
        assertThat(decoder.decode("fixture")).isSameAs(jwt);
        properties.setFailOpen(false);
        assertThatThrownBy(() -> decoder.decode("fixture")).isInstanceOf(BadJwtException.class);
    }
}
