package com.eagle.websocket.session;

import com.eagle.websocket.properties.WebSocketProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 基于 Redis Pub/Sub（Redisson {@link RTopic}）的 WebSocket 集群消息分发器。
 *
 * <p>任一实例调用 {@link #dispatchToUser} 或 {@link #dispatchBroadcast} 时，
 * 将消息发布到共享 Redis Topic；所有实例收到后各自通过本地 {@link SimpMessagingTemplate}
 * 投递给连接在本节点的客户端会话。
 *
 * @author eagle
 */
@Slf4j
@RequiredArgsConstructor
public class RedisWebSocketMessageDispatcher implements WebSocketMessageDispatcher {

    private final RedissonClient redissonClient;
    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectMapper objectMapper;
    private final WebSocketProperties properties;

    private volatile int listenerId = -1;

    @PostConstruct
    public void subscribe() {
        String topicName = properties.getCluster().getTopic();
        RTopic topic = redissonClient.getTopic(topicName, StringCodec.INSTANCE);
        this.listenerId = topic.addListener(String.class,
                (channel, rawMessage) -> handleClusterMessageJson(rawMessage));
        log.info("[Eagle WebSocket] Subscribed cluster topic: {}", topicName);
    }

    @PreDestroy
    public void unsubscribe() {
        if (listenerId != -1) {
            redissonClient.getTopic(properties.getCluster().getTopic(), StringCodec.INSTANCE)
                    .removeListener(listenerId);
            listenerId = -1;
        }
    }

    @Override
    public void dispatchToUser(String userId, String destination, Object payload) {
        publish(new WebSocketClusterMessage(
                WebSocketClusterMessage.Type.USER,
                userId,
                destination,
                objectMapper.writeValueAsString(payload)));
    }

    @Override
    public void dispatchBroadcast(String destination, Object payload) {
        publish(new WebSocketClusterMessage(
                WebSocketClusterMessage.Type.BROADCAST,
                null,
                destination,
                objectMapper.writeValueAsString(payload)));
    }

    private void publish(WebSocketClusterMessage message) {
        RTopic topic = redissonClient.getTopic(properties.getCluster().getTopic(), StringCodec.INSTANCE);
        topic.publish(objectMapper.writeValueAsString(message));
    }

    void handleClusterMessageJson(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) {
            return;
        }
        try {
            handleClusterMessage(objectMapper.readValue(rawMessage, WebSocketClusterMessage.class));
        } catch (Exception ex) {
            log.warn("[Eagle WebSocket] Failed to deserialize cluster message: {}", ex.getMessage());
        }
    }

    void handleClusterMessage(WebSocketClusterMessage message) {
        if (message == null || message.destination() == null || message.payloadJson() == null) {
            return;
        }
        try {
            JsonNode payload = objectMapper.readTree(message.payloadJson());
            if (message.type() == WebSocketClusterMessage.Type.USER && message.userId() != null) {
                messagingTemplate.convertAndSendToUser(message.userId(), message.destination(), payload);
            } else if (message.type() == WebSocketClusterMessage.Type.BROADCAST) {
                messagingTemplate.convertAndSend(message.destination(), payload);
            }
        } catch (Exception ex) {
            log.warn("[Eagle WebSocket] Failed to dispatch cluster message to {}: {}",
                    message.destination(), ex.getMessage());
        }
    }
}
