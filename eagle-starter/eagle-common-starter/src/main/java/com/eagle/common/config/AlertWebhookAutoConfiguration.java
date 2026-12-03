package com.eagle.common.config;

import com.eagle.common.alert.AlertService;
import com.eagle.common.alert.AlertWebhookProperties;
import com.eagle.common.alert.WebhookAlertService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

/**
 * Webhook 告警通知自动配置。
 *
 * <p>排列在 {@link EagleCommonAutoConfiguration} 之前：当环境配置了 {@code eagle.alert.webhook.url} 时，
 * 注册 {@link WebhookAlertService} 替代默认日志兜底实现；若业务服务已自定义 {@link AlertService} Bean，
 * 仍允许通过 {@code @ConditionalOnMissingBean} 覆盖。
 *
 * @author eagle
 */
@AutoConfiguration(before = EagleCommonAutoConfiguration.class)
@ConditionalOnClass(ObjectMapper.class)
@ConditionalOnProperty(prefix = "eagle.alert.webhook", name = "url")
@EnableConfigurationProperties(AlertWebhookProperties.class)
public class AlertWebhookAutoConfiguration {

    /**
     * 注册基于 HTTP Webhook 的告警服务实现。
     *
     * @param properties           Webhook 配置属性
     * @param objectMapperProvider 可选 Jackson 3 ObjectMapper 提供者
     * @return WebhookAlertService 实例
     */
    @Bean
    @ConditionalOnMissingBean(AlertService.class)
    public AlertService webhookAlertService(AlertWebhookProperties properties,
                                            ObjectProvider<ObjectMapper> objectMapperProvider) {
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        return new WebhookAlertService(properties, objectMapper);
    }
}
