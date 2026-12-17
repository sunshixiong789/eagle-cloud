package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("JwtWebSocketChannelInterceptor")
class JwtWebSocketChannelInterceptorTest {

    @Mock
    JwtDecoder jwtDecoder;

    @Mock
    EagleJwtAuthenticationConverter converter;

    @Mock
    MessageChannel channel;

    @ParameterizedTest
    @EnumSource(value = StompCommand.class, names = {"CONNECT", "STOMP"})
    void bindsAuthenticatedUserIdToTheSession(StompCommand command) {
        JwtWebSocketChannelInterceptor interceptor =
                new JwtWebSocketChannelInterceptor(jwtDecoder, converter, new WebSocketProperties());
        Jwt jwt = Jwt.withTokenValue("valid-token")
                .header("alg", "RS256")
                .claim(SecurityConstants.DETAILS_USER_ID, 42L)
                .build();
        when(jwtDecoder.decode("valid-token")).thenReturn(jwt);
        when(converter.convert(jwt)).thenReturn(new TestingAuthenticationToken("user", null));

        Message<?> frame = connectMessage(command, "Bearer valid-token");
        Message<?> authenticated = interceptor.preSend(frame, channel);
        StompHeaderAccessor accessor =
                MessageHeaderAccessor.getAccessor(authenticated, StompHeaderAccessor.class);

        assertEquals("42", accessor.getUser().getName());
    }

    @Nested
    @DisplayName("CONNECT")
    class Connect {

        @Test
        @DisplayName("JWT 过期时应抛出明确过期异常并跳过认证转换")
        void shouldThrowExpiredMessageWhenJwtExpired() {
            JwtWebSocketChannelInterceptor interceptor =
                    new JwtWebSocketChannelInterceptor(jwtDecoder, converter, new WebSocketProperties());
            when(jwtDecoder.decode("expired-token"))
                    .thenThrow(new JwtValidationException(
                            "Jwt expired",
                            List.of(new OAuth2Error(
                                    "invalid_token",
                                    "Jwt expired at 2026-06-15T10:32:30Z",
                                    null))));

            BadCredentialsException ex = assertThrows(
                    BadCredentialsException.class,
                    () -> interceptor.preSend(connectMessage(StompCommand.CONNECT, "Bearer expired-token"), channel));

            assertEquals("STOMP CONNECT JWT 已过期", ex.getMessage());
            verify(converter, never()).convert(any());
        }
    }

    @Test
    void restrictsClientAccessToPrivateBrokerDestinations() {
        JwtWebSocketChannelInterceptor interceptor =
                new JwtWebSocketChannelInterceptor(jwtDecoder, converter, new WebSocketProperties());

        assertThrows(AccessDeniedException.class, () ->
                interceptor.preSend(frame(StompCommand.SUBSCRIBE, "/queue/internal"), channel));
        assertThrows(AccessDeniedException.class, () ->
                interceptor.preSend(frame(StompCommand.SEND, "/user/42/queue/messages"), channel));

        Message<byte[]> subscription = frame(StompCommand.SUBSCRIBE, "/user/queue/messages");
        assertSame(subscription, interceptor.preSend(subscription, channel));
    }

    private static Message<byte[]> frame(StompCommand command, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setDestination(destination);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> connectMessage(StompCommand command, String authorization) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId("session-1");
        accessor.addNativeHeader("Authorization", authorization);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("长连接超限拒绝不影响其他租户，重复断开只释放一次")
    void shouldReleaseSessionOnceWhenDisconnected() {
        var properties = new WebSocketProperties();
        properties.setTenantSessionLimit(1);
        var guard = new JwtWebSocketChannelInterceptor(jwtDecoder, converter, properties);
        guard.occupy("a", "alpha");
        assertThrows(AccessDeniedException.class, () -> guard.occupy("b", "alpha"));
        guard.occupy("c", "beta");
        guard.release("a");
        guard.occupy("b", "alpha");
        guard.release("a");
        assertThrows(AccessDeniedException.class, () -> guard.occupy("d", "alpha"));
    }
}
