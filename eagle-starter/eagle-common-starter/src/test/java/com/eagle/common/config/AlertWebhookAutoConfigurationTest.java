package com.eagle.common.config;

import com.eagle.common.alert.AlertService;
import com.eagle.common.alert.AlertSeverity;
import com.eagle.common.alert.AlertWebhookProperties;
import com.eagle.common.alert.LoggingAlertService;
import com.eagle.common.alert.WebhookAlertService;
import com.eagle.common.alert.WebhookFormat;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.MessageSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AlertWebhookAutoConfiguration} 自动配置测试。
 */
@DisplayName("AlertWebhookAutoConfiguration")
class AlertWebhookAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    AlertWebhookAutoConfiguration.class,
                    EagleCommonAutoConfiguration.class))
            .withBean(MessageSource.class, () -> Mockito.mock(MessageSource.class))
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new);

    @Test
    @DisplayName("未配置 eagle.alert.webhook.url 时回退到 LoggingAlertService")
    void shouldUseLoggingAlertServiceWhenUrlNotConfigured() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AlertService.class);
            assertThat(context.getBean(AlertService.class)).isInstanceOf(LoggingAlertService.class);
        });
    }

    @Test
    @DisplayName("配置 eagle.alert.webhook.url 时装配 WebhookAlertService 并绑定属性")
    void shouldUseWebhookAlertServiceWhenUrlConfigured() {
        contextRunner
                .withPropertyValues(
                        "eagle.alert.webhook.url=https://hooks.example.com/feishu",
                        "eagle.alert.webhook.format=FEISHU",
                        "eagle.alert.webhook.min-severity=WARN")
                .run(context -> {
                    assertThat(context).hasSingleBean(AlertService.class);
                    assertThat(context.getBean(AlertService.class)).isInstanceOf(WebhookAlertService.class);
                    AlertWebhookProperties props = context.getBean(AlertWebhookProperties.class);
                    assertThat(props.getFormat()).isEqualTo(WebhookFormat.FEISHU);
                    assertThat(props.getMinSeverity()).isEqualTo(AlertSeverity.WARN);
                });
    }

    @Test
    @DisplayName("业务服务提供自定义 AlertService Bean 时优先使用自定义实现")
    void shouldRespectCustomAlertServiceBean() {
        AlertService custom = Mockito.mock(AlertService.class);
        contextRunner
                .withPropertyValues("eagle.alert.webhook.url=https://hooks.example.com/feishu")
                .withBean(AlertService.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(AlertService.class);
                    assertThat(context.getBean(AlertService.class)).isSameAs(custom);
                });
    }
}
