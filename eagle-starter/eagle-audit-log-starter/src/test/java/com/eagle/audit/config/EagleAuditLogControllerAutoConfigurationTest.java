package com.eagle.audit.config;

import com.eagle.audit.application.AuditLogApplicationService;
import com.eagle.audit.interfaces.controller.AuditLogController;
import com.eagle.audit.repository.AuditLogRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link EagleAuditLogControllerAutoConfiguration} 自动配置测试。
 */
@DisplayName("EagleAuditLogControllerAutoConfiguration")
class EagleAuditLogControllerAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EagleAuditLogControllerAutoConfiguration.class))
            .withBean(AuditLogRepository.class, () -> Mockito.mock(AuditLogRepository.class));

    @Test
    @DisplayName("未标注 @EnableEagleAuditLogController 时不注册查询接口与服务")
    void shouldNotRegisterControllerWithoutAnnotation() {
        contextRunner.run(context -> assertThat(context)
                .doesNotHaveBean(AuditLogApplicationService.class)
                .doesNotHaveBean(AuditLogController.class));
    }

    @Test
    @DisplayName("标注 @EnableEagleAuditLogController 时注册 AuditLogApplicationService 与 AuditLogController")
    void shouldRegisterControllerWhenAnnotationPresent() {
        contextRunner
                .withUserConfiguration(EnableControllerConfig.class)
                .run(context -> assertThat(context)
                        .hasSingleBean(AuditLogApplicationService.class)
                        .hasSingleBean(AuditLogController.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableEagleAuditLogController
    static class EnableControllerConfig {
    }
}
