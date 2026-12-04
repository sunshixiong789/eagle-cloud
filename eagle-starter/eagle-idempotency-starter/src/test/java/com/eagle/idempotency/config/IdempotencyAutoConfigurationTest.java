package com.eagle.idempotency.config;

import com.eagle.idempotency.aspect.IdempotencyAspect;
import com.eagle.idempotency.controller.IdempotencyTokenController;
import com.eagle.idempotency.properties.IdempotencyProperties;
import com.eagle.idempotency.support.IdempotencyTokenResolver;
import com.eagle.idempotency.support.ServletIdempotencyTokenResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DisplayName("幂等 Starter 自动装配")
class IdempotencyAutoConfigurationTest {

    private final AutoConfigurations configuration = AutoConfigurations.of(IdempotencyAutoConfiguration.class);

    private final WebApplicationContextRunner servletRunner = new WebApplicationContextRunner()
            .withConfiguration(configuration)
            .withBean(RedissonClient.class, () -> mock(RedissonClient.class))
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    @DisplayName("Servlet 上下文注册默认解析器、切面与控制器，并绑定幂等配置")
    void shouldRegisterServletComponentsWhenDependenciesArePresent() {
        servletRunner.withPropertyValues(
                "eagle.idempotency.token-expire-seconds=17",
                "eagle.idempotency.result-cache-seconds=83",
                "eagle.idempotency.key-prefix=sample:")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(IdempotencyAspect.class)
                            .hasSingleBean(IdempotencyTokenController.class)
                            .hasSingleBean(IdempotencyTokenResolver.class);
                    assertThat(context.getBean(IdempotencyTokenResolver.class))
                            .isInstanceOf(ServletIdempotencyTokenResolver.class);
                    var properties = context.getBean(IdempotencyProperties.class);
                    assertThat(properties.getTokenExpireSeconds()).isEqualTo(17);
                    assertThat(properties.getResultCacheSeconds()).isEqualTo(83);
                    assertThat(properties.getKeyPrefix()).isEqualTo("sample:");

                    var request = new MockHttpServletRequest();
                    request.addHeader("X-Request-Key", "request-17");
                    var previous = RequestContextHolder.getRequestAttributes();
                    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
                    try {
                        var resolver = context.getBean(IdempotencyTokenResolver.class);
                        assertThat(resolver.resolveToken("X-Request-Key")).isEqualTo("request-17");
                        assertThat(resolver.resolveToken("X-Unset-Header")).isNull();
                    } finally {
                        RequestContextHolder.setRequestAttributes(previous);
                    }
                });
    }

    @Test
    @DisplayName("应用可以替换 Servlet 默认解析器、切面和控制器")
    void shouldBackOffWhenApplicationProvidesCustomComponents() {
        IdempotencyTokenResolver resolver = header -> "custom";
        var aspect = mock(IdempotencyAspect.class);
        var controller = mock(IdempotencyTokenController.class);

        servletRunner.withBean(IdempotencyTokenResolver.class, () -> resolver)
                .withBean(IdempotencyAspect.class, () -> aspect)
                .withBean(IdempotencyTokenController.class, () -> controller)
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(IdempotencyTokenResolver.class)
                            .hasSingleBean(IdempotencyAspect.class)
                            .hasSingleBean(IdempotencyTokenController.class)
                            .doesNotHaveBean(ServletIdempotencyTokenResolver.class);
                    assertThat(context.getBean(IdempotencyTokenResolver.class)).isSameAs(resolver);
                    assertThat(context.getBean(IdempotencyAspect.class)).isSameAs(aspect);
                    assertThat(context.getBean(IdempotencyTokenController.class)).isSameAs(controller);
                });
    }

    @Test
    @DisplayName("非 Servlet 容器提供自定义解析器时仍可注册幂等切面")
    void shouldRegisterAspectWhenNonServletApplicationSuppliesAResolver() {
        new ApplicationContextRunner().withConfiguration(configuration)
                .withBean(RedissonClient.class, () -> mock(RedissonClient.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(IdempotencyTokenResolver.class, () -> header -> "custom")
                .run(context -> assertThat(context)
                        .hasSingleBean(IdempotencyAspect.class)
                        .hasSingleBean(IdempotencyTokenResolver.class)
                        .doesNotHaveBean(ServletIdempotencyTokenResolver.class));
    }

    @Test
    @DisplayName("类路径没有 Redisson 时跳过幂等自动装配")
    void shouldSkipAutoConfigurationWhenRedissonIsAbsent() {
        new ApplicationContextRunner().withConfiguration(configuration)
                .withClassLoader(new FilteredClassLoader(RedissonClient.class))
                .run(context -> assertThat(context)
                        .doesNotHaveBean(IdempotencyAspect.class)
                        .doesNotHaveBean(IdempotencyTokenController.class)
                        .doesNotHaveBean(IdempotencyProperties.class));
    }
}
