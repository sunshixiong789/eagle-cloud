package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.realtime.domain.port.ChatPushPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
class WebSocketSessionManager implements ChatPushPort {

    private static final String PUBLIC_CHAT_DESTINATION = "/topic/public";
    private static final String PRIVATE_CHAT_DESTINATION = "/queue/private";

    private final WebSocketMessageDispatcher dispatcher;
    private final WebSocketMetrics metrics;

    @Override
    public void sendPrivate(String userId, Object payload) {
        if (TenantRuntime.isEnabled()) {
            String tenantId = requireValidTenantId();
            String scopedPrefix = tenantId + ":";
            String scopedUser;
            if (userId.startsWith(scopedPrefix)) {
                scopedUser = userId;
            } else if (userId.contains(":")) {
                throw TenantContextErrorCode.TENANT_HEADER_MISMATCH.toForbiddenException();
            } else {
                scopedUser = scopedPrefix + userId;
            }
            sendToUser(scopedUser, PRIVATE_CHAT_DESTINATION, payload);
            return;
        }
        sendToUser(userId, PRIVATE_CHAT_DESTINATION, payload);
    }

    @Override
    public void broadcastPublic(Object payload) {
        if (TenantRuntime.isEnabled()) {
            String tenantId = requireValidTenantId();
            broadcast("/topic/tenants/" + tenantId + "/public", payload);
            return;
        }
        broadcast(PUBLIC_CHAT_DESTINATION, payload);
    }

    private String requireValidTenantId() {
        String tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || !TenantIdValidator.isValid(tenantId)) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }
        return tenantId;
    }

    void sendToUser(String userId, String destination, Object payload) {
        send(destination, () -> dispatcher.dispatchToUser(userId, destination, payload));
    }

    void broadcast(String destination, Object payload) {
        send(destination, () -> dispatcher.dispatchBroadcast(destination, payload));
    }

    private void send(String destination, Runnable delivery) {
        try {
            delivery.run();
            metrics.onMessageSent();
        } catch (RuntimeException ex) {
            log.warn("[WebSocket] Failed to send message to {}", destination, ex);
        }
    }
}
