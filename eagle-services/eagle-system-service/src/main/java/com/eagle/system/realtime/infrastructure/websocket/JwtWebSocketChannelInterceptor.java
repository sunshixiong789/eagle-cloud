package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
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

import java.util.Map;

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
class JwtWebSocketChannelInterceptor implements ExecutorChannelInterceptor {

    static final String SESSION_TENANT_ID_ATTR = "EAGLE_WS_TENANT_ID";

    private static final String BEARER_PREFIX = "Bearer ";
    private static final ThreadLocal<@Nullable String> PREVIOUS_TENANT_ID = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> TENANT_CONTEXT_BOUND = new ThreadLocal<>();

    private final JwtDecoder jwtDecoder;
    private final EagleJwtAuthenticationConverter converter;
    private final WebSocketProperties properties;
    private final Map<String, String> sessions = new java.util.HashMap<>();
    private final Map<String, Integer> counts = new java.util.HashMap<>();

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
            validateDestination(command, accessor);
        }
        return message;
    }

    @Override
    public @Nullable Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
        if (!TenantRuntime.isEnabled()) {
            return message;
        }
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        String tenantId = resolveSessionTenantId(accessor);
        if (TenantIdValidator.isValid(tenantId)) {
            PREVIOUS_TENANT_ID.set(TenantContextHolder.getTenantId());
            TENANT_CONTEXT_BOUND.set(Boolean.TRUE);
            TenantContextHolder.setTenantId(tenantId);
        }
        return message;
    }

    @Override
    public void afterMessageHandled(Message<?> message, MessageChannel channel,
                                    MessageHandler handler, @Nullable Exception ex) {
        if (!Boolean.TRUE.equals(TENANT_CONTEXT_BOUND.get())) {
            return;
        }
        String previous = PREVIOUS_TENANT_ID.get();
        PREVIOUS_TENANT_ID.remove();
        TENANT_CONTEXT_BOUND.remove();
        if (TenantIdValidator.isValid(previous)) {
            TenantContextHolder.setTenantId(previous);
        } else {
            TenantContextHolder.clear();
        }
    }

    private void validateDestination(StompCommand command, StompHeaderAccessor accessor) {
        String destination = accessor.getDestination();
        if (destination == null) {
            return;
        }
        String userPrefix = properties.getUserPrefix();
        String userDestinationPrefix = userPrefix.endsWith("/") ? userPrefix : userPrefix + "/";
        if (destination.startsWith(WebSocketConfiguration.QUEUE_PREFIX)
                || (command == StompCommand.SEND && destination.startsWith(userDestinationPrefix))) {
            throw new AccessDeniedException("STOMP 客户端不能直接访问私信投递地址");
        }
        if (command == StompCommand.SUBSCRIBE && TenantRuntime.isEnabled()) {
            String rawTopicPrefix = properties.getTopicPrefix();
            String normalizedTopicPrefix = rawTopicPrefix.endsWith("/") ? rawTopicPrefix : rawTopicPrefix + "/";
            if (destination.equals(rawTopicPrefix) || destination.startsWith(normalizedTopicPrefix)) {
                String sessionTenantId = resolveSessionTenantId(accessor);
                if (!TenantIdValidator.isValid(sessionTenantId)) {
                    throw new AccessDeniedException("STOMP 会话缺少有效的租户上下文");
                }
                String expectedPrefix = normalizedTopicPrefix + "tenants/" + sessionTenantId + "/";
                if (!destination.startsWith(expectedPrefix)) {
                    throw new AccessDeniedException("不允许订阅跨租户或未隔离的主题: " + destination);
                }
            }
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
        if (TenantRuntime.isEnabled()) {
            String tenantId = jwt.getClaimAsString(SecurityConstants.DETAILS_TENANT_ID);
            if (tenantId == null || !TenantIdValidator.isValid(tenantId)) {
                log.warn("[WebSocket] STOMP CONNECT JWT 缺少或包含非法 {} claim, sessionId={}",
                        SecurityConstants.DETAILS_TENANT_ID, accessor.getSessionId());
                throw new BadCredentialsException(
                        "JWT 缺少或包含非法 " + SecurityConstants.DETAILS_TENANT_ID + " claim");
            }
            occupy(accessor.getSessionId(), tenantId);
            Map<String, Object> sessionAttrs = accessor.getSessionAttributes();
            if (sessionAttrs != null) {
                sessionAttrs.put(SESSION_TENANT_ID_ATTR, tenantId);
            }
            String scopedPrincipalName = tenantId + ":" + userId;
            accessor.setUser(new WebSocketUserPrincipal(scopedPrincipalName, tenantId, auth));
            log.debug("[WebSocket] STOMP CONNECT 认证通过, sessionId={}, userId={}, tenantId={}",
                    accessor.getSessionId(), userId, tenantId);
            return;
        }
        accessor.setUser(new WebSocketUserPrincipal(userId.toString(), auth));

        log.debug("[WebSocket] STOMP CONNECT 认证通过, sessionId={}, userId={}",
                accessor.getSessionId(), userId);
    }

    private @Nullable String resolveSessionTenantId(@Nullable StompHeaderAccessor accessor) {
        if (accessor == null) {
            return null;
        }
        if (accessor.getUser() instanceof WebSocketUserPrincipal principal
                && TenantIdValidator.isValid(principal.getTenantId())) {
            return principal.getTenantId();
        }
        Map<String, Object> attrs = accessor.getSessionAttributes();
        if (attrs != null && attrs.get(SESSION_TENANT_ID_ATTR) instanceof String attrTenantId) {
            return attrTenantId;
        }
        return null;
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

    synchronized void occupy(@Nullable String sessionId, String tenant) {
        if (sessionId == null || sessions.containsKey(sessionId)) {
            throw new BadCredentialsException("无效或重复的会话");
        }
        if (counts.getOrDefault(tenant, 0) >= properties.getTenantSessionLimit()) {
            log.warn("租户 WebSocket 会话已满 tenant={}", tenant);
            throw new AccessDeniedException("租户连接数已达上限");
        }
        sessions.put(sessionId, tenant);
        counts.merge(tenant, 1, Integer::sum);
    }

    @org.springframework.context.event.EventListener
    public void disconnected(org.springframework.web.socket.messaging.SessionDisconnectEvent event) {
        release(event.getSessionId());
    }

    synchronized void release(String sessionId) {
        String tenant = sessions.remove(sessionId);
        if (tenant != null) {
            counts.computeIfPresent(tenant, (key, size) -> size == 1 ? null : size - 1);
        }
    }
}
