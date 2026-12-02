package com.eagle.system.message.announcement.infrastructure.push;

import com.eagle.redis.util.RedissonTopicUtil;
import com.eagle.system.message.domain.port.RealtimePushPort;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 在每个 system-service 实例启动时订阅 {@link AnnouncementBroadcastTopics#TOPIC}，
 * 收到广播后通过 {@link RealtimePushPort#broadcastLocally} 投递给本实例的 STOMP 连接。
 *
 * <p>所有实例都订阅同一个 channel，Redis pub/sub 一次发布触发所有实例本地推送，
 * 共同覆盖全部在线 WebSocket 连接，无单点。
 *
 * @author sunshixiong
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnnouncementBroadcastSubscriber {

    /** STOMP 客户端订阅路径：{@code /topic/announcements}（无需 user 前缀，全员可订阅）。 */
    public static final String DESTINATION = "/topic/announcements";

    private final RedissonTopicUtil redissonTopicUtil;
    private final RealtimePushPort realtimePushPort;

    @PostConstruct
    void subscribe() {
        redissonTopicUtil.subscribe(
                AnnouncementBroadcastTopics.TOPIC,
                AnnouncementBroadcastMessage.class,
                AnnouncementBroadcastTopics.LISTENER_KEY,
                (channel, message) -> {
                    try {
                        realtimePushPort.broadcastLocally(DESTINATION, message);
                        log.debug("announcement broadcast pushed locally: id={}", message.id());
                    } catch (Exception e) {
                        log.warn("announcement local WebSocket broadcast failed: id={}", message.id(), e);
                    }
                });
        log.info("subscribed to announcement broadcast channel: {}", AnnouncementBroadcastTopics.TOPIC);
    }
}
