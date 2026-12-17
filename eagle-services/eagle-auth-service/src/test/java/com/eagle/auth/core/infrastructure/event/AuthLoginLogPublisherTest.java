package com.eagle.auth.core.infrastructure.event;

import com.eagle.amqp.publisher.DomainEventPublisher;
import com.eagle.common.metrics.BusinessMetrics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.annotation.Async;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("AuthLoginLogPublisher")
class AuthLoginLogPublisherTest {

    @Mock
    private DomainEventPublisher domainEventPublisher;

    @Mock
    private BusinessMetrics metrics;

    @InjectMocks
    private AuthLoginLogPublisher loginLogPublisher;

    @Test
    @DisplayName("publish 应携带正确 topic 和 tag 委托 DomainEventPublisher 发送")
    void shouldPublishLoginLogEvent() {
        var event = new LoginLogIntegrationEvent(1L, "alice", "127.0.0.1", "Chrome", true, null);

        loginLogPublisher.publish(event);

        verify(domainEventPublisher).publish(AuthLoginLogPublisher.TOPIC, AuthLoginLogPublisher.TAG, event);
    }

    @Test
    @DisplayName("MQ 发送失败时应记录日志但不向上抛出异常")
    void shouldSwallowPublishException() {
        var event = new LoginLogIntegrationEvent(1L, "alice", "127.0.0.1", "Chrome", false, "bad");
        doThrow(new RuntimeException("broker down"))
                .when(domainEventPublisher)
                .publish(AuthLoginLogPublisher.TOPIC, AuthLoginLogPublisher.TAG, event);

        assertThatCode(() -> loginLogPublisher.publish(event)).doesNotThrowAnyException();
        verify(metrics).increment("login.log.failures", "stage", "publish");
    }

    @Test
    @DisplayName("publish 方法应标注 @Async(\"taskExecutor\") 避免阻塞登录线程")
    void shouldBeAsyncWithTaskExecutor() throws NoSuchMethodException {
        Method publish = AuthLoginLogPublisher.class.getMethod("publish", LoginLogIntegrationEvent.class);
        Async async = publish.getAnnotation(Async.class);

        assertThat(async).isNotNull();
        assertThat(async.value()).isEqualTo("taskExecutor");
    }
}
