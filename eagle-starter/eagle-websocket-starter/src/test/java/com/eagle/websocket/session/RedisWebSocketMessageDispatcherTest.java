package com.eagle.websocket.session;

import com.eagle.websocket.properties.WebSocketProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.api.listener.MessageListener;
import org.redisson.client.codec.StringCodec;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RedisWebSocketMessageDispatcher} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RedisWebSocketMessageDispatcher")
class RedisWebSocketMessageDispatcherTest {

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RTopic topic;

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    private ObjectMapper objectMapper;
    private WebSocketProperties properties;
    private RedisWebSocketMessageDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        properties = new WebSocketProperties();
        properties.getCluster().setEnabled(true);
        properties.getCluster().setTopic("eagle:ws:test");
        dispatcher = new RedisWebSocketMessageDispatcher(
                redissonClient, messagingTemplate, objectMapper, properties);
    }

    @Test
    @DisplayName("dispatchToUser 与 dispatchBroadcast 通过 Redis Topic 发布 JSON 集群消息")
    void shouldPublishClusterMessagesToRedisTopic() {
        when(redissonClient.getTopic("eagle:ws:test", StringCodec.INSTANCE)).thenReturn(topic);

        dispatcher.dispatchToUser("1001", "/queue/messages", Map.of("title", "hi"));
        dispatcher.dispatchBroadcast("/topic/news", Map.of("title", "all"));

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(topic, org.mockito.Mockito.times(2)).publish(captor.capture());

        WebSocketClusterMessage userMsg = objectMapper.readValue(
                captor.getAllValues().get(0), WebSocketClusterMessage.class);
        assertThat(userMsg.type()).isEqualTo(WebSocketClusterMessage.Type.USER);
        assertThat(userMsg.userId()).isEqualTo("1001");
        assertThat(userMsg.destination()).isEqualTo("/queue/messages");
        assertThat(userMsg.payloadJson()).contains("\"title\":\"hi\"");

        WebSocketClusterMessage broadcastMsg = objectMapper.readValue(
                captor.getAllValues().get(1), WebSocketClusterMessage.class);
        assertThat(broadcastMsg.type()).isEqualTo(WebSocketClusterMessage.Type.BROADCAST);
        assertThat(broadcastMsg.userId()).isNull();
        assertThat(broadcastMsg.destination()).isEqualTo("/topic/news");
    }

    @Test
    @DisplayName("订阅收到集群 JSON 消息后正确反序列化并转交本地 SimpMessagingTemplate")
    @SuppressWarnings("unchecked")
    void shouldForwardReceivedClusterMessagesLocally() {
        when(redissonClient.getTopic("eagle:ws:test", StringCodec.INSTANCE)).thenReturn(topic);
        when(topic.addListener(eq(String.class), any(MessageListener.class)))
                .thenReturn(99);

        dispatcher.subscribe();

        String userPayloadJson = objectMapper.writeValueAsString(new WebSocketClusterMessage(
                WebSocketClusterMessage.Type.USER,
                "42",
                "/queue/messages",
                "{\"id\":1}"));
        String broadcastPayloadJson = objectMapper.writeValueAsString(new WebSocketClusterMessage(
                WebSocketClusterMessage.Type.BROADCAST,
                null,
                "/topic/announcements",
                "{\"id\":2}"));

        dispatcher.handleClusterMessageJson(userPayloadJson);
        dispatcher.handleClusterMessageJson(broadcastPayloadJson);
        dispatcher.handleClusterMessageJson("not-json");
        dispatcher.handleClusterMessageJson("  ");

        ArgumentCaptor<JsonNode> nodeCaptor = ArgumentCaptor.forClass(JsonNode.class);
        verify(messagingTemplate).convertAndSendToUser(eq("42"), eq("/queue/messages"), nodeCaptor.capture());
        assertThat(nodeCaptor.getValue().get("id").asInt()).isEqualTo(1);

        verify(messagingTemplate).convertAndSend(eq("/topic/announcements"), nodeCaptor.capture());
        assertThat(nodeCaptor.getValue().get("id").asInt()).isEqualTo(2);

        dispatcher.unsubscribe();
        verify(topic).removeListener(99);
    }
}
