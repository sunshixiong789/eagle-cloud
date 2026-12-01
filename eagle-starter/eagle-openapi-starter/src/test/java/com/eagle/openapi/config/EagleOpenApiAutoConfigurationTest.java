package com.eagle.openapi.config;

import com.eagle.openapi.properties.OpenApiProperties;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
                            .hasSingleBean(OperationCustomizer.class)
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
    }
}
