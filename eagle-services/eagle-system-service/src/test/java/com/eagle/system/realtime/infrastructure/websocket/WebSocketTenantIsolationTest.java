package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.common.metrics.BusinessMetrics;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import com.eagle.system.message.announcement.domain.event.AnnouncementPublishedEvent;
import com.eagle.system.message.announcement.domain.model.AnnouncementCategory;
import com.eagle.system.message.announcement.domain.model.TargetType;
import com.eagle.system.message.domain.event.UserMessageCreatedEvent;
import com.eagle.system.message.domain.model.MessageCategory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("STOMP WebSocket 多租户隔离测试")
class WebSocketTenantIsolationTest {

    @Mock
    private JwtDecoder jwtDecoder;
    @Mock
    private MessageChannel channel;
    @Mock
    private WebSocketMessageDispatcher dispatcher;

    private JwtWebSocketChannelInterceptor interceptor;
    private WebSocketSessionManager sessionManager;

    @BeforeEach
    void setUp() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        interceptor = new JwtWebSocketChannelInterceptor(
                jwtDecoder, new EagleJwtAuthenticationConverter(), new WebSocketProperties());
        sessionManager = new WebSocketSessionManager(
                dispatcher, new WebSocketMetrics(new SimpleMeterRegistry()));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("CONNECT 携带有效 tenant_id 时生成租户命名空间 Principal 并写入会话属性")
    void shouldScopePrincipalAndSessionAttributesOnConnect() {
        Jwt jwt = jwtWithTenant(101L, "t-alpha");
        when(jwtDecoder.decode("tok-alpha")).thenReturn(jwt);

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setSessionId("sess-1");
        accessor.setSessionAttributes(new HashMap<>());
        accessor.addNativeHeader("Authorization", "Bearer tok-alpha");
        accessor.setLeaveMutable(true);
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        interceptor.preSend(msg, channel);

        StompHeaderAccessor updated = MessageHeaderAccessor.getAccessor(msg, StompHeaderAccessor.class);
        assertThat(updated).isNotNull();
        assertThat(updated.getUser()).isInstanceOf(WebSocketUserPrincipal.class);
        WebSocketUserPrincipal principal = (WebSocketUserPrincipal) updated.getUser();
        assertThat(principal.getName()).isEqualTo("t-alpha:101");
        assertThat(principal.getTenantId()).isEqualTo("t-alpha");
        assertThat(updated.getSessionAttributes())
                .containsEntry(JwtWebSocketChannelInterceptor.SESSION_TENANT_ID_ATTR, "t-alpha");
    }

    @Test
    @DisplayName("CONNECT 在开启多租户时缺少 tenant_id 声明必须拒绝建连")
    void shouldRejectConnectWhenTenantClaimMissing() {
        Jwt jwt = Jwt.withTokenValue("tok-missing")
                .header("alg", "none")
                .subject("alice")
                .claim(SecurityConstants.DETAILS_USERNAME, "alice")
                .claim(SecurityConstants.DETAILS_USER_ID, 101L)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        when(jwtDecoder.decode("tok-missing")).thenReturn(jwt);

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setSessionId("sess-2");
        accessor.setSessionAttributes(new HashMap<>());
        accessor.addNativeHeader("Authorization", "Bearer tok-missing");
        accessor.setLeaveMutable(true);
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertThatThrownBy(() -> interceptor.preSend(msg, channel))
                .isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("SUBSCRIBE 仅允许订阅当前租户隔离主题，拒绝全局与跨租户主题")
    void shouldEnforceTenantScopedTopicsOnSubscribe() {
        WebSocketUserPrincipal principal = new WebSocketUserPrincipal(
                "t-alpha:101", "t-alpha", new TestingAuthenticationToken("alice", null, "ROLE_user"));

        Message<byte[]> allowedAnnouncement = subscribeFrame("/topic/tenants/t-alpha/announcements", principal);
        Message<byte[]> allowedChat = subscribeFrame("/topic/tenants/t-alpha/public", principal);
        Message<byte[]> allowedPrivateQueue = subscribeFrame("/user/queue/messages", principal);

        assertThat(interceptor.preSend(allowedAnnouncement, channel)).isSameAs(allowedAnnouncement);
        assertThat(interceptor.preSend(allowedChat, channel)).isSameAs(allowedChat);
        assertThat(interceptor.preSend(allowedPrivateQueue, channel)).isSameAs(allowedPrivateQueue);

        assertThatThrownBy(() -> interceptor.preSend(
                subscribeFrame("/topic/announcements", principal), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(
                subscribeFrame("/topic/public", principal), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(
                subscribeFrame("/topic/tenants/t-beta/announcements", principal), channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("beforeHandle 绑定租户上下文并在 afterMessageHandled 精确恢复清理")
    void shouldBindAndRestoreTenantContextAroundMessageHandling() {
        TenantContextHolder.setTenantId("0");
        WebSocketUserPrincipal principal = new WebSocketUserPrincipal(
                "t-alpha:101", "t-alpha", new TestingAuthenticationToken("alice", null, "ROLE_user"));
        Message<byte[]> frame = sendFrame("/app/broadcast-message", principal);
        MessageHandler handler = mock(MessageHandler.class);

        interceptor.beforeHandle(frame, channel, handler);
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-alpha");

        interceptor.afterMessageHandled(frame, channel, handler, new RuntimeException("boom"));
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("0");

        TenantContextHolder.clear();
        interceptor.beforeHandle(frame, channel, handler);
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-alpha");
        interceptor.afterMessageHandled(frame, channel, handler, null);
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }

    @Test
    @DisplayName("MessageRealtimePushListener 按租户路由私信 Principal 与公告 Topic，缺租户时跳过")
    void shouldRouteRealtimeEventsByTenantAndSkipWhenTenantMissing() {
        WebSocketSessionManager spyManager = mock(WebSocketSessionManager.class);
        MessageRealtimePushListener listener = new MessageRealtimePushListener(spyManager, mock(BusinessMetrics.class));

        UserMessageCreatedEvent unboundMsg = new UserMessageCreatedEvent(
                1L, 101L, MessageCategory.SYSTEM, "unbound", "body");
        AnnouncementPublishedEvent unboundAnnouncement = new AnnouncementPublishedEvent(
                2L, AnnouncementCategory.SYSTEM, TargetType.ALL, "unbound", "body");
        listener.onMessageCreated(unboundMsg);
        listener.onAnnouncementPublished(unboundAnnouncement);
        verifyNoInteractions(spyManager);

        TenantContextHolder.setTenantId("t-alpha");
        UserMessageCreatedEvent msgEvent = new UserMessageCreatedEvent(
                3L, 101L, MessageCategory.SYSTEM, "hello", "body");
        AnnouncementPublishedEvent annEvent = new AnnouncementPublishedEvent(
                4L, AnnouncementCategory.SYSTEM, TargetType.ALL, "notice", "body");
        TenantContextHolder.clear();

        listener.onMessageCreated(msgEvent);
        listener.onAnnouncementPublished(annEvent);

        verify(spyManager).sendToUser(eq("t-alpha:101"), eq("/queue/messages"), any(Map.class));
        verify(spyManager).broadcast(eq("/topic/tenants/t-alpha/announcements"), any());
    }

    @Test
    @DisplayName("WebSocketSessionManager 公共聊天与私信投递遵循租户上下文并拦截跨租户目标")
    void shouldScopeChatBroadcastAndPrivateDestinationsByTenant() {
        assertThatThrownBy(() -> sessionManager.broadcastPublic("hello"))
                .isInstanceOf(ForbiddenException.class)
                .hasFieldOrPropertyWithValue("errorCode", TenantContextErrorCode.TENANT_CONTEXT_MISSING);

        TenantContextHolder.setTenantId("t-alpha");
        sessionManager.broadcastPublic("hello");
        sessionManager.sendPrivate("202", "dm");
        sessionManager.sendPrivate("t-alpha:202", "dm2");

        verify(dispatcher).dispatchBroadcast("/topic/tenants/t-alpha/public", "hello");
        verify(dispatcher).dispatchToUser("t-alpha:202", "/queue/private", "dm");
        verify(dispatcher).dispatchToUser("t-alpha:202", "/queue/private", "dm2");

        assertThatThrownBy(() -> sessionManager.sendPrivate("t-beta:202", "leak"))
                .isInstanceOf(ForbiddenException.class)
                .hasFieldOrPropertyWithValue("errorCode", TenantContextErrorCode.TENANT_HEADER_MISMATCH);
    }

    private static Jwt jwtWithTenant(Long userId, String tenantId) {
        return Jwt.withTokenValue("tok")
                .header("alg", "none")
                .subject("alice")
                .claim(SecurityConstants.DETAILS_USERNAME, "alice")
                .claim(SecurityConstants.DETAILS_USER_ID, userId)
                .claim(SecurityConstants.DETAILS_TENANT_ID, tenantId)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
    }

    private static Message<byte[]> subscribeFrame(String destination, WebSocketUserPrincipal principal) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(destination);
        accessor.setUser(principal);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> sendFrame(String destination, WebSocketUserPrincipal principal) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination(destination);
        accessor.setUser(principal);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
