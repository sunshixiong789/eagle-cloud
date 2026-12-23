package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.domain.port.OnlineUserPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("BlacklistAwareJwtDecoder")
class BlacklistAwareJwtDecoderTest {

    private JwtDecoder delegate;
    private OnlineUserPort onlineUserPort;
    private BlacklistAwareJwtDecoder decoder;

    @BeforeEach
    void setUp() {
        delegate = mock(JwtDecoder.class);
        onlineUserPort = mock(OnlineUserPort.class);
        decoder = new BlacklistAwareJwtDecoder(onlineUserPort, delegate);
    }

    @Test
    @DisplayName("不黑名单拦截时应返回JWT")
    void shouldReturnJwtWhenNotBlacklisted() {
        Jwt jwt = jwtWithJti("jti-1");
        when(delegate.decode("token")).thenReturn(jwt);
        when(onlineUserPort.isBlacklisted("jti-1")).thenReturn(false);

        assertSame(jwt, decoder.decode("token"));
    }

    @Test
    @DisplayName("黑名单拦截时应抛出")
    void shouldThrowWhenBlacklisted() {
        Jwt jwt = jwtWithJti("jti-2");
        when(delegate.decode("token")).thenReturn(jwt);
        when(onlineUserPort.isBlacklisted("jti-2")).thenReturn(true);

        BadJwtException ex = assertThrows(BadJwtException.class, () -> decoder.decode("token"));
        assertEquals("Token has been revoked", ex.getMessage());
    }

    @Test
    @DisplayName("JTI缺失时应返回JWT")
    void shouldReturnJwtWhenJtiMissing() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("alice")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        when(delegate.decode("token")).thenReturn(jwt);

        assertSame(jwt, decoder.decode("token"));
    }

    @Test
    @DisplayName("JTI 为空白字符串时应拒绝认证")
    void shouldRejectBlankJti() {
        Jwt jwt = jwtWithJti("   ");
        when(delegate.decode("token")).thenReturn(jwt);

        assertThrows(BadJwtException.class, () -> decoder.decode("token"));
    }

    private Jwt jwtWithJti(String jti) {
        return Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .jti(jti)
                .subject("alice")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
    }

    @Test
    @DisplayName("未初始化时拒绝解码，初始化后无效凭据不能进入撤权查询")
    void shouldRejectBadInputWhenInitializingDecoder() {
        var actual = new BlacklistAwareJwtDecoder((selector, context) -> java.util.List.of(), onlineUserPort);
        assertThrows(IllegalStateException.class, () -> actual.decode("fixture"));
        actual.init();
        actual.init();
        assertThrows(JwtException.class, () -> actual.decode("fixture"));
        org.mockito.Mockito.verifyNoInteractions(onlineUserPort);
    }
}
