package com.eagle.audit.config;

import com.eagle.audit.application.AuditLogApplicationService;
import com.eagle.audit.interfaces.controller.AuditLogController;
import com.eagle.audit.interfaces.dto.AuditLogQueryRequest;
import com.eagle.audit.properties.AuditLogProperties;
import com.eagle.audit.repository.AuditLogRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    @DisplayName("@PreAuthorize 中的 @auditLogProperties 别名应解析到配置属性 Bean 并正确鉴权")
    void shouldResolveAuditLogPropertiesAliasInPreAuthorizeMethodSecurity() {
        AuditLogRepository repo = Mockito.mock(AuditLogRepository.class);
        Mockito.when(repo.findAll(
                Mockito.<org.springframework.data.jpa.domain.Specification<com.eagle.audit.model.AuditLogRecord>>any(),
                Mockito.any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(Page.empty());

        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        EagleAuditLogAutoConfiguration.class,
                        EagleAuditLogControllerAutoConfiguration.class))
                .withUserConfiguration(EnableControllerAndMethodSecurityConfig.class)
                .withBean(AuditLogRepository.class, () -> repo)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues("eagle.audit-log.permit-role=auditor")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean("auditLogProperties", AuditLogProperties.class))
                            .isSameAs(context.getBean(AuditLogProperties.class));

                    AuditLogController controller = context.getBean(AuditLogController.class);
                    try {
                        SecurityContextHolder.getContext().setAuthentication(
                                new TestingAuthenticationToken("alice", "pw", "ROLE_auditor"));
                        assertThat(controller.query(new AuditLogQueryRequest(), PageRequest.of(0, 20)))
                                .isEmpty();

                        SecurityContextHolder.getContext().setAuthentication(
                                new TestingAuthenticationToken("bob", "pw", "ROLE_user"));
                        assertThatThrownBy(() -> controller.query(
                                new AuditLogQueryRequest(), PageRequest.of(0, 20)))
                                .isInstanceOf(AccessDeniedException.class);
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableEagleAuditLogController
    static class EnableControllerConfig {
    }

    @Configuration(proxyBeanMethods = false)
    @EnableEagleAuditLogController
    @EnableMethodSecurity
    static class EnableControllerAndMethodSecurityConfig {
    }
}
