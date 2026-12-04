package com.eagle.redis.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.api.listener.MessageListener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Redisson 主题订阅")
class RedissonTopicUtilTest {

    private static final String TOPIC = "events";
    private static final String OTHER_TOPIC = "events-retry";
    private static final String KEY = "processor";

    @Mock
    RedissonClient client;
    @Mock
    RTopic topic;
    @Mock
    RTopic otherTopic;
    @Mock
    MessageListener<String> listener;

    private RedissonTopicUtil topics;

    @BeforeEach
    void setUp() {
        topics = new RedissonTopicUtil(client);
    }

    @Test
    @DisplayName("相同主题和监听键去重，取消订阅后允许重新订阅")
    void shouldRegisterOnlyOnceWhenSubscriptionIsRepeated() {
        when(client.getTopic(TOPIC)).thenReturn(topic);
        when(topic.addListener(String.class, listener)).thenReturn(7, 11);

        topics.subscribe(TOPIC, String.class, KEY, listener);
        topics.subscribe(TOPIC, String.class, KEY, listener);
        verify(topic).addListener(String.class, listener);

        topics.unsubscribe(TOPIC, KEY);
        topics.unsubscribe(TOPIC, KEY);
        topics.subscribe(TOPIC, String.class, KEY, listener);
        topics.unsubscribe(TOPIC, KEY);

        verify(topic, times(2)).addListener(String.class, listener);
        verify(topic).removeListener(7);
        verify(topic).removeListener(11);
    }

    @Test
    @DisplayName("清除一个主题的订阅时保留其他主题的同名监听器")
    void shouldKeepOtherSubscriptionWhenTopicIsCleared() {
        when(client.getTopic(TOPIC)).thenReturn(topic);
        when(client.getTopic(OTHER_TOPIC)).thenReturn(otherTopic);
        when(topic.addListener(String.class, listener)).thenReturn(7);
        when(otherTopic.addListener(String.class, listener)).thenReturn(11);

        topics.subscribe(TOPIC, String.class, KEY, listener);
        topics.subscribe(OTHER_TOPIC, String.class, KEY, listener);
        topics.unsubscribeAll(TOPIC);
        topics.unsubscribe(TOPIC, KEY);
        topics.unsubscribe(OTHER_TOPIC, KEY);

        verify(topic).removeAllListeners();
        verify(topic, never()).removeListener(7);
        verify(otherTopic).removeListener(11);
    }

    @Test
    @DisplayName("从未订阅过的监听键无需访问 Redis")
    void shouldAvoidRedisWhenSubscriptionIsUnknown() {
        topics.unsubscribe(TOPIC, KEY);

        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("发布消息时返回实际收到该消息的订阅者数")
    void shouldReturnDeliveryCountWhenMessageIsPublished() {
        when(client.getTopic(TOPIC)).thenReturn(topic);
        when(topic.publish("updated")).thenReturn(2L);
        when(topic.countSubscribers()).thenReturn(3L);

        assertThat(topics.publish(TOPIC, "updated")).isEqualTo(2L);
        assertThat(topics.countSubscribers(TOPIC)).isEqualTo(3L);
    }
}
