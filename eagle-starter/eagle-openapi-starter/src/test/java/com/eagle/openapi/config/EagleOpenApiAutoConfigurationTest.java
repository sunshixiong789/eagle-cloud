package com.eagle.openapi.config;

import com.eagle.common.web.ApiDeprecation;
import com.eagle.openapi.properties.OpenApiProperties;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link EagleOpenApiAutoConfiguration} 单元测试。
 */
@DisplayName("EagleOpenApiAutoConfiguration")
class EagleOpenApiAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EagleOpenApiAutoConfiguration.class));

    @Test
    @DisplayName("注册 OpenAPI 与 OperationCustomizer 并绑定基础信息与 authServerUrl")
    void shouldRegisterOpenApiAndOperationCustomizer() {
        contextRunner
                .withPropertyValues(
                        "eagle.openapi.title=System API",
                        "eagle.openapi.version=v2.0.0",
                        "eagle.openapi.description=Desc",
                        "eagle.openapi.auth-server-url=http://127.0.0.1:9090")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(OpenAPI.class)
                            .hasBean("preAuthorizeOperationCustomizer")
                            .hasBean("apiDeprecationOperationCustomizer")
                            .hasSingleBean(OpenApiCustomizer.class)
                            .hasSingleBean(OpenApiProperties.class);

                    OpenAPI openApi = context.getBean(OpenAPI.class);
                    assertThat(openApi.getInfo().getTitle()).isEqualTo("System API");
                    assertThat(openApi.getInfo().getVersion()).isEqualTo("v2.0.0");
                    assertThat(openApi.getInfo().getDescription()).isEqualTo("Desc");
                    assertThat(openApi.getServers()).hasSize(1);
                    assertThat(openApi.getServers().getFirst().getUrl()).isEqualTo("/");
                    assertThat(openApi.getComponents().getSecuritySchemes()).containsKeys("BearerAuth", "OAuth2");
                    assertThat(openApi.getComponents().getSecuritySchemes().get("OAuth2")
                            .getFlows().getAuthorizationCode().getTokenUrl())
                            .isEqualTo("http://127.0.0.1:9090/oauth2/token");
                });
    }

    @Test
    @DisplayName("OperationCustomizer 正确解析 permitAll / hasRole / isAuthenticated / 本人校验")
    void shouldCustomizeOperationsBasedOnPreAuthorize() throws NoSuchMethodException {
        EagleOpenApiAutoConfiguration config = new EagleOpenApiAutoConfiguration(new OpenApiProperties());
        OperationCustomizer customizer = config.preAuthorizeOperationCustomizer();

        Operation publicOp = customizer.customize(new Operation(), handlerMethod("publicEndpoint"));
        assertThat(publicOp.getSecurity()).isEmpty();
        assertThat(publicOp.getDescription()).contains("公开接口");

        Operation roleOp = customizer.customize(new Operation(), handlerMethod("adminEndpoint"));
        assertThat(roleOp.getDescription()).contains("`admin`");

        Operation authOp = customizer.customize(new Operation(), handlerMethod("authenticatedEndpoint"));
        assertThat(authOp.getDescription()).contains("需要登录");

        Operation selfOp = customizer.customize(new Operation(), handlerMethod("selfEndpoint"));
        assertThat(selfOp.getDescription()).contains("仅限本人操作");

        Operation plainOp = customizer.customize(new Operation(), handlerMethod("plainEndpoint"));
        assertThat(plainOp.getDescription()).isNull();
    }

    @Test
    @DisplayName("默认过滤 /internal/** 路径；关闭 exclude-internal-paths 时保留")
    void shouldFilterInternalPathsByDefaultAndKeepWhenDisabled() {
        EagleOpenApiAutoConfiguration defaultConfig = new EagleOpenApiAutoConfiguration(new OpenApiProperties());
        OpenApiCustomizer defaultFilter = defaultConfig.internalPathFilteringOpenApiCustomizer();

        OpenAPI openApi = new OpenAPI().paths(new Paths()
                .addPathItem("/api/v1/users", new PathItem())
                .addPathItem("/internal/accounts/1", new PathItem())
                .addPathItem("/internal", new PathItem()));
        defaultFilter.customise(openApi);
        assertThat(openApi.getPaths()).containsOnlyKeys("/api/v1/users");

        OpenApiProperties keepProps = new OpenApiProperties();
        keepProps.setExcludeInternalPaths(false);
        OpenApiCustomizer keepFilter = new EagleOpenApiAutoConfiguration(keepProps).internalPathFilteringOpenApiCustomizer();
        OpenAPI kept = new OpenAPI().paths(new Paths()
                .addPathItem("/api/v1/users", new PathItem())
                .addPathItem("/internal/accounts/1", new PathItem()));
        keepFilter.customise(kept);
        assertThat(kept.getPaths()).containsKeys("/api/v1/users", "/internal/accounts/1");
    }

    @Test
    @DisplayName("OperationCustomizer 正确解析方法/类级 @ApiDeprecation 与 @Deprecated")
    void shouldCustomizeDeprecatedOperations() throws NoSuchMethodException {
        EagleOpenApiAutoConfiguration config = new EagleOpenApiAutoConfiguration(new OpenApiProperties());
        OperationCustomizer deprecationCustomizer = config.apiDeprecationOperationCustomizer();

        Operation methodDeprecated = deprecationCustomizer.customize(new Operation(), handlerMethod("legacyEndpoint"));
        assertThat(methodDeprecated.getDeprecated()).isTrue();
        assertThat(methodDeprecated.getDescription())
                .contains("1.2.0")
                .contains("2026-07-01")
                .contains("/api/v2/orders")
                .contains("统一迁移至 v2");

        Operation javaDeprecated = deprecationCustomizer.customize(new Operation(), handlerMethod("javaDeprecatedEndpoint"));
        assertThat(javaDeprecated.getDeprecated()).isTrue();
        assertThat(javaDeprecated.getDescription()).contains("接口已弃用");

        Operation classDeprecated = deprecationCustomizer.customize(
                new Operation(),
                new HandlerMethod(new DeprecatedController(), DeprecatedController.class.getDeclaredMethod("ping")));
        assertThat(classDeprecated.getDeprecated()).isTrue();
        assertThat(classDeprecated.getDescription()).contains("/api/v2/ping");

        Operation active = deprecationCustomizer.customize(new Operation(), handlerMethod("plainEndpoint"));
        assertThat(active.getDeprecated()).isNull();
    }

    private HandlerMethod handlerMethod(String name) throws NoSuchMethodException {
        Method method = SampleController.class.getDeclaredMethod(name);
        return new HandlerMethod(new SampleController(), method);
    }

    static class SampleController {
        @PreAuthorize("permitAll()")
        void publicEndpoint() {}

        @PreAuthorize("hasRole('admin')")
        void adminEndpoint() {}

        @PreAuthorize("isAuthenticated()")
        void authenticatedEndpoint() {}

        @PreAuthorize("#userId == authentication.principal.id")
        void selfEndpoint() {}

        void plainEndpoint() {}

        @ApiDeprecation(since = "1.2.0", sunset = "2026-07-01", replacement = "/api/v2/orders", reason = "统一迁移至 v2")
        void legacyEndpoint() {}

        @Deprecated
        void javaDeprecatedEndpoint() {}
    }

    @ApiDeprecation(replacement = "/api/v2/ping")
    static class DeprecatedController {
        void ping() {}
    }
}
