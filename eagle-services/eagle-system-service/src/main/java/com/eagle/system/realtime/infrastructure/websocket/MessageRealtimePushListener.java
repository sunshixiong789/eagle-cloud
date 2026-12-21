package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.common.metrics.BusinessMetrics;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.message.announcement.domain.event.AnnouncementPublishedEvent;
import com.eagle.system.message.domain.event.UserMessageCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;

/**
 * 站内消息与全员公告的实时推送领域事件监听器。
 *
 * <p>在消息域持久化事务提交后异步触发，经 {@link WebSocketSessionManager} 和
 * {@link WebSocketMessageDispatcher} 统一路由到单机或 Redis 集群节点，避免业务域自建广播通道。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageRealtimePushListener {

    /** 客户端私信订阅路径：{@code /user/queue/messages}（Spring 自动加 {@code /user/{userId}/} 前缀）。 */
    static final String USER_MESSAGE_DESTINATION = "/queue/messages";

    /** STOMP 全员公告订阅路径：{@code /topic/announcements}。 */
    static final String ANNOUNCEMENT_DESTINATION = "/topic/announcements";

    private final WebSocketSessionManager sessionManager;
    private final BusinessMetrics metrics;

    /**
     * 站内消息发布载体的轻量 DTO（保持既有 JSON 字段契约：id、category、title、content）。
     *
     * @param id       公告 ID
     * @param category 公告分类编码
     * @param title    公告标题
     * @param content  公告正文
     */
    record AnnouncementBroadcastPayload(
            Long id,
            String category,
            String title,
            String content) {
    }

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMessageCreated(UserMessageCreatedEvent event) {
        try {
            Map<String, Object> payload = Map.of(
                    "id", event.getMessageId(),
                    "category", event.getCategoryName(),
                    "title", event.getTitle(),
                    "content", event.getContent()
            );
            if (TenantRuntime.isEnabled()) {
                String tenantId = event.getTenantId();
                if (!TenantIdValidator.isValid(tenantId)) {
                    log.warn("[WebSocket] 忽略缺少有效租户 ID 的站内消息实时推送: messageId={}, tenantId={}",
                            event.getMessageId(), tenantId);
                    return;
                }
                sessionManager.sendToUser(tenantId + ":" + event.getUserId(), USER_MESSAGE_DESTINATION, payload);
                return;
            }
            sessionManager.sendToUser(String.valueOf(event.getUserId()), USER_MESSAGE_DESTINATION, payload);
            log.debug("user-message pushed via WebSocket: id={}, userId={}",
                    event.getMessageId(), event.getUserId());
        } catch (RuntimeException ex) {
            // 推送失败不影响业务——用户下次拉列表能看到历史
            metrics.increment("realtime.failures", "type", "message");
            log.warn("站内信实时推送失败 eventId={} 原因={}", event.getEventId(), ex.getClass().getSimpleName());
        }
    }

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnnouncementPublished(AnnouncementPublishedEvent event) {
        // 等待事务提交和异步分派可能跨过截止时间。
        var deadline = event.getExpireTime();
        if (deadline != null && !deadline.isAfter(java.time.LocalDateTime.now())) {
            return;
        }
        // 仅 ALL 全员公告走 WebSocket 实时广播；ROLE/TAG 定向公告不上 WS，防止越权泄漏。
        if (!event.isBroadcastToAll()) {
            log.debug("announcement broadcast skipped (non-ALL target): id={}, target={}",
                    event.getAnnouncementId(), event.getTargetTypeName());
            return;
        }
        try {
            var payload = new AnnouncementBroadcastPayload(
                    event.getAnnouncementId(),
                    event.getCategoryName(),
                    event.getTitle(),
                    event.getContent()
            );
            if (TenantRuntime.isEnabled()) {
                String tenantId = event.getTenantId();
                if (!TenantIdValidator.isValid(tenantId)) {
                    log.warn("[WebSocket] 忽略缺少有效租户 ID 的全员公告广播: announcementId={}, tenantId={}",
                            event.getAnnouncementId(), tenantId);
                    return;
                }
                sessionManager.broadcast("/topic/tenants/" + tenantId + "/announcements", payload);
                return;
            }
            sessionManager.broadcast(ANNOUNCEMENT_DESTINATION, payload);
            log.info("announcement broadcast dispatched: id={}", event.getAnnouncementId());
        } catch (RuntimeException ex) {
            metrics.increment("realtime.failures", "type", "announcement");
            log.warn("公告实时推送失败 eventId={} 原因={}", event.getEventId(), ex.getClass().getSimpleName());
        }
    }
}
