package com.eagle.system.message.infrastructure.messaging;

import com.eagle.system.message.domain.port.MessageWriteGuard;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.common.alert.AlertService;
import com.eagle.system.message.application.event.SendUserMessageMessage;
import com.eagle.system.message.application.service.SendMessageApplicationService;
import com.eagle.system.message.domain.model.UserMessage;
import com.eagle.system.message.domain.repository.UserMessageRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SendUserMessageConsumerTest {

    @Test
    @DisplayName("缺少业务键时沿用事件 ID，重投不重复生成站内信")
    void shouldDeduplicateWhenMessageIsReplayedWithoutBusinessKey() {
        var repository = mock(UserMessageRepository.class);
        var consumer = new SendUserMessageConsumer(new AmqpProperties(), new SendMessageApplicationService(repository, mock(MessageWriteGuard.class)), mock(JdbcTemplate.class));
        var event = new SendUserMessageMessage();
        event.setUserId(21L);
        event.setTitle("状态更新");
        event.setContent("已完成");
        event.setEventId("source-1");
        event.setBizKey(" ");
        String key = "event:" + event.getEventId();
        var saved = UserMessage.create(21L, com.eagle.system.message.domain.model.MessageCategory.SYSTEM,
                "状态更新", "已完成", key);
        when(repository.findByBizKey(key)).thenReturn(java.util.Optional.empty(), java.util.Optional.of(saved));
        when(repository.save(any(UserMessage.class))).thenAnswer(call -> call.getArgument(0));
        consumer.handle(event);
        consumer.handle(event);
        verify(repository).save(argThat(message -> key.equals(message.getBizKey())));
    }

    @Test
    @DisplayName("独立反序列化重投保留源身份，缺少两种标识时进入解析失败路径")
    void shouldRequireSourceIdentityWhenRedelivered() {
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        for (String body : java.util.List.of("{}", "{\"eventId\":null}", "{\"eventId\":\"\"}",
                "{\"eventId\":\" \",\"bizKey\":\" \"}")) {
            assertThatThrownBy(() -> mapper.readValue(body, SendUserMessageMessage.class))
                    .hasRootCauseInstanceOf(IllegalArgumentException.class);
        }
        for (String body : java.util.List.of("{\"eventId\":\"stable\"}", "{\"bizKey\":\"explicit\"}")) {
            var first = mapper.readValue(body, SendUserMessageMessage.class);
            var retry = mapper.readValue(body, SendUserMessageMessage.class);
            org.assertj.core.api.Assertions.assertThat(first.getEventId()).isNotBlank().isEqualTo(retry.getEventId());
        }
        var invalid = new SendUserMessageMessage();
        invalid.setTitle("测试");
        invalid.setUserId(1L);
        invalid.setContent("测试");
        var service = mock(SendMessageApplicationService.class);
        assertThatThrownBy(() -> new SendUserMessageConsumer(new AmqpProperties(), service, mock(JdbcTemplate.class)).handle(invalid))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("坏消息拒绝确认，耗尽后只持久化失败元数据并告警")
    void shouldRecordFailureWhenRequiredContentIsMissing() {
        var service = mock(SendMessageApplicationService.class);
        var event = new SendUserMessageMessage();
        event.setEventId("source-2");
        event.setTitle("不应写入告警的标题");
        event.setUserId(21L);
        var consumer = new SendUserMessageConsumer(new AmqpProperties(), service, mock(JdbcTemplate.class));
        assertThatThrownBy(() -> consumer.handle(event)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(service);
        var jdbc = mock(JdbcTemplate.class);
        var alerts = mock(AlertService.class);
        new SendUserMessageDlqListener(new AmqpProperties(), alerts, jdbc).handleDeadLetter(event, 4);
        verify(jdbc).update(contains("INSERT INTO user_message_failure"),
                org.mockito.ArgumentMatchers.eq(event.getEventId()), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(4));
        verify(alerts).send(argThat(a -> !a.toString().contains(event.getTitle())));
    }
}
