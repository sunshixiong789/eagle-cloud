package com.eagle.audit.config;

import com.eagle.audit.aspect.AuditLogAspect;
import com.eagle.audit.context.AuditLogUserProvider;
import com.eagle.audit.context.SecurityAuditLogUserProvider;
import com.eagle.audit.handler.AuditLogHandler;
import com.eagle.audit.handler.JpaAuditLogHandler;
import com.eagle.audit.handler.LoggingAuditLogHandler;
import com.eagle.audit.listener.AuditLogEventListener;
import com.eagle.audit.model.AuditLogRecord;
import com.eagle.audit.repository.AuditLogRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DisplayName("审计日志自动装配")
class EagleAuditLogAutoConfigurationTest {

    private static final String MODEL_PACKAGE = AuditLogRecord.class.getPackageName();
    private static final String REPOSITORY_PACKAGE = AuditLogRepository.class.getPackageName();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EagleAuditLogAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    @DisplayName("缺少 JPA 和安全配置时，使用日志处理器与匿名操作者")
    void shouldUseFallbackBeansWhenOptionalConfigurationsAreAbsent() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(AuditLogHandler.class)
                    .hasSingleBean(LoggingAuditLogHandler.class)
                    .hasSingleBean(AuditLogAspect.class)
                    .hasSingleBean(AuditLogEventListener.class);
            AuditLogUserProvider provider = context.getBean(AuditLogUserProvider.class);
            assertThat(provider.getCurrentUserId()).isEqualTo("anonymous");
            assertThat(provider.getCurrentUserName()).isEqualTo("anonymous");
        });
    }

    @Test
    @DisplayName("启用 JPA 时使用持久化处理器，并在业务扫描包后追加审计包")
    void shouldAppendAuditPackagesWhenBusinessPackageIsUnrelated() {
        jpaRunner("example.application").run(context -> {
            assertThat(context).hasSingleBean(AuditLogHandler.class).hasSingleBean(JpaAuditLogHandler.class);
            assertThat(AutoConfigurationPackages.get(context.getBeanFactory()))
                    .containsExactly("example.application", REPOSITORY_PACKAGE, MODEL_PACKAGE);
        });
    }

    @Test
    @DisplayName("业务扫描已包含审计包的祖先包时不再追加子包")
    void shouldAvoidDuplicateScanWhenAncestorPackageIsRegistered() {
        jpaRunner("com.eagle").run(context ->
                assertThat(AutoConfigurationPackages.get(context.getBeanFactory())).containsExactly("com.eagle"));
    }

    @Test
    @DisplayName("只追加尚未注册的审计包")
    void shouldAppendOnlyMissingPackageWhenOneAuditPackageIsAlreadyRegistered() {
        jpaRunner(REPOSITORY_PACKAGE).run(context ->
                assertThat(AutoConfigurationPackages.get(context.getBeanFactory()))
                        .containsExactly(REPOSITORY_PACKAGE, MODEL_PACKAGE));
    }

    @Test
    @DisplayName("存在 JWT 集成时以 Security 操作者提供者替换匿名回退")
    void shouldPreferSecurityUserProviderWhenJwtIsAvailable() {
        runner.withConfiguration(AutoConfigurations.of(EagleAuditLogSecurityAutoConfiguration.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(AuditLogUserProvider.class)
                        .hasSingleBean(SecurityAuditLogUserProvider.class));
    }

    @Test
    @DisplayName("JWT 可选依赖缺失时仍可装配匿名操作者")
    void shouldKeepAnonymousProviderWhenJwtIsMissing() {
        runner.withConfiguration(AutoConfigurations.of(EagleAuditLogSecurityAutoConfiguration.class))
                .withClassLoader(new FilteredClassLoader(Jwt.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditLogUserProvider.class);
                    assertThat(context.getBean(AuditLogUserProvider.class).getCurrentUserId())
                            .isEqualTo("anonymous");
                });
    }

    @Test
    @DisplayName("应用自定义操作者提供者优先于匿名和 Security 实现")
    void shouldRespectApplicationUserProviderWhenOneIsSupplied() {
        AuditLogUserProvider custom = mock(AuditLogUserProvider.class);
        runner.withConfiguration(AutoConfigurations.of(EagleAuditLogSecurityAutoConfiguration.class))
                .withBean(AuditLogUserProvider.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditLogUserProvider.class);
                    assertThat(context.getBean(AuditLogUserProvider.class)).isSameAs(custom);
                });
    }

    private ApplicationContextRunner jpaRunner(String basePackage) {
        return runner.withConfiguration(AutoConfigurations.of(EagleAuditLogJpaAutoConfiguration.class))
                .withBean(AuditLogRepository.class, () -> mock(AuditLogRepository.class))
                .withInitializer(context -> context.addBeanFactoryPostProcessor(
                        (BeanDefinitionRegistryPostProcessor) registry ->
                                AutoConfigurationPackages.register(registry, basePackage)));
    }
}
