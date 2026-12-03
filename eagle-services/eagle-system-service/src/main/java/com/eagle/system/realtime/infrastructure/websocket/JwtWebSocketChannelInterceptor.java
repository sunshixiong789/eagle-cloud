package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.stereotype.Component;

/**
 * STOMP CONNECT 帧的 JWT 鉴权拦截器。
 *
 * <p>HTTP 层 {@code /ws-stomp/**} 被 {@code eagle.resource-server.permit-paths} 放行
 * (SockJS 探针无法注入 Authorization 头),真实身份校验在 STOMP CONNECT 帧上完成:
 * <ul>
 *   <li>读取 STOMP 原生 {@code Authorization: Bearer <jwt>} 头</li>
 *   <li>用 {@link JwtDecoder} 校验签名 / 过期 / issuer (由 starter 配置)</li>
 *   <li>用 {@link EagleJwtAuthenticationConverter} 转换为含 {@code EagleUser} 的 Authentication</li>
 *   <li>包装为 {@link WebSocketUserPrincipal} (getName 返回 userId 字符串),
 *       对齐业务侧 {@code sendToUser(userId, ...)} 的路由键</li>
 * </ul>
 *
 * <p>校验失败抛 {@link AuthenticationCredentialsNotFoundException} / {@link BadCredentialsException},
 * Spring STOMP 框架会向客户端发送 STOMP ERROR 帧并关闭 WebSocket 会话。
 */
@Slf4j
@Component
@RequiredArgsConstructor
class JwtWebSocketChannelInterceptor implements ChannelInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtDecoder jwtDecoder;
    private final EagleJwtAuthenticationConverter converter;
    private final WebSocketProperties properties;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }

        StompCommand command = accessor.getCommand();
        if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
            authenticate(accessor, accessor.getFirstNativeHeader("Authorization"));
        } else if (command == StompCommand.SEND || command == StompCommand.SUBSCRIBE) {
            validateDestination(command, accessor.getDestination());
        }
        return message;
    }

    private void validateDestination(StompCommand command, @Nullable String destination) {
        if (destination == null) {
            return;
        }
        String userPrefix = properties.getUserPrefix();
        String userDestinationPrefix = userPrefix.endsWith("/") ? userPrefix : userPrefix + "/";
        if (destination.startsWith(WebSocketConfiguration.QUEUE_PREFIX)
                || (command == StompCommand.SEND && destination.startsWith(userDestinationPrefix))) {
            throw new AccessDeniedException("STOMP 客户端不能直接访问私信投递地址");
        }
    }

    private void authenticate(StompHeaderAccessor accessor, @Nullable String token) {
        if (token == null || token.isBlank()) {
            log.warn("[WebSocket] STOMP CONNECT 缺少 Authorization 头, sessionId={}",
                    accessor.getSessionId());
            throw new AuthenticationCredentialsNotFoundException(
                    "STOMP CONNECT 缺少 Authorization 头");
        }

        String raw = token.startsWith(BEARER_PREFIX) ? token.substring(BEARER_PREFIX.length()) : token;

        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(raw);
        } catch (JwtException ex) {
            if (isExpiredJwt(ex)) {
                log.debug("[WebSocket] STOMP CONNECT JWT 已过期, sessionId={}, reason={}",
                        accessor.getSessionId(), ex.getMessage());
                throw new BadCredentialsException("STOMP CONNECT JWT 已过期", ex);
            }
            log.warn("[WebSocket] STOMP CONNECT JWT 校验失败, sessionId={}, reason={}",
                    accessor.getSessionId(), ex.getMessage());
            throw new BadCredentialsException("STOMP CONNECT JWT 校验失败", ex);
        }

        Long userId = jwt.getClaim(SecurityConstants.DETAILS_USER_ID);
        if (userId == null) {
            log.warn("[WebSocket] STOMP CONNECT JWT 缺少 {} claim, sessionId={}",
                    SecurityConstants.DETAILS_USER_ID, accessor.getSessionId());
            throw new BadCredentialsException(
                    "JWT 缺少 " + SecurityConstants.DETAILS_USER_ID + " claim");
        }

        AbstractAuthenticationToken auth = converter.convert(jwt);
        accessor.setUser(new WebSocketUserPrincipal(userId.toString(), auth));

        log.debug("[WebSocket] STOMP CONNECT 认证通过, sessionId={}, userId={}",
                accessor.getSessionId(), userId);
    }

    private boolean isExpiredJwt(JwtException ex) {
        if (ex instanceof JwtValidationException validationException) {
            return validationException.getErrors().stream()
                    .anyMatch(error -> containsExpiredMessage(error.getDescription()));
        }
        return containsExpiredMessage(ex.getMessage());
    }

    private boolean containsExpiredMessage(@Nullable String message) {
        return message != null && message.contains("Jwt expired");
    }
}
