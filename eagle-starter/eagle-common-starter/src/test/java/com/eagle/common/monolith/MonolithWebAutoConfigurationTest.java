package com.eagle.common.monolith;

import com.eagle.common.constant.SecurityConstants;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class MonolithWebAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MonolithWebAutoConfiguration.class));

    @Test
    @DisplayName("非 monolith 模式不应激活单体 Web 自动装配")
    void shouldNotActivateWhenMicroserviceMode() {
        contextRunner
                .withPropertyValues("eagle.deployment.mode=microservice")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(MonolithInternalPathBlockingFilter.class);
                    assertThat(context).doesNotHaveBean(MonolithPrefixStripFilter.class);
                    assertThat(context).doesNotHaveBean("monolithCorsFilter");
                });
    }

    @Test
    @DisplayName("monolith 模式应注册 CORS、内部路径阻断与前缀剥离过滤器")
    void shouldRegisterFiltersWhenMonolithMode() {
        contextRunner
                .withPropertyValues("eagle.deployment.mode=monolith")
                .run(context -> {
                    assertThat(context).hasSingleBean(MonolithInternalPathBlockingFilter.class);
                    assertThat(context).hasSingleBean(MonolithPrefixStripFilter.class);
                    assertThat(context).hasBean("monolithCorsFilter");
                });
    }

    @Test
    @DisplayName("prod 环境启用 allowCredentials 且使用通配源时应 fail-fast")
    void shouldFailFastInProdWhenWildcardCorsWithCredentials() {
        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=prod",
                        "eagle.deployment.mode=monolith")
                .run(context -> assertThat(context).hasFailed());

        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=staging",
                        "eagle.deployment.mode=monolith",
                        "eagle.monolith.cors.allowed-origin-patterns[0]=https://*")
                .run(context -> assertThat(context).hasFailed());

        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=prod",
                        "eagle.deployment.mode=monolith",
                        "eagle.monolith.cors.allowed-origin-patterns[0]= ")
                .run(context -> assertThat(context).hasFailed());

        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=prod",
                        "eagle.deployment.mode=monolith",
                        "eagle.monolith.cors.allowed-origin-patterns[0]=https://app.example.com")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    @DisplayName("内部路径阻断过滤器应拦截 internal 与带前缀 actuator，允许根 actuator 并剥离伪造内部令牌")
    void shouldBlockInternalPathsAndStripSpoofedInternalHeader() throws Exception {
        MonolithInternalPathBlockingFilter filter = new MonolithInternalPathBlockingFilter();

        for (String blocked : List.of(
                "/internal/ping",
                "/auth/internal/accounts",
                "/auth/%69nternal/accounts",
                "/auth/internal;v=1/accounts",
                "/system/actuator/health")) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", blocked);
            MockHttpServletResponse res = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(req, res, chain);
            assertThat(res.getStatus()).isEqualTo(403);
            assertThat(chain.getRequest()).isNull();
            assertThat(res.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        }

        MockHttpServletRequest allowedReq = new MockHttpServletRequest("GET", "/actuator/health");
        allowedReq.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, "spoofed-token");
        allowedReq.addHeader("X-Custom", "keep");
        MockHttpServletResponse allowedRes = new MockHttpServletResponse();
        AtomicReference<HttpServletRequest> forwarded = new AtomicReference<>();
        filter.doFilter(allowedReq, allowedRes, (request, response) -> forwarded.set((HttpServletRequest) request));

        assertThat(allowedRes.getStatus()).isEqualTo(200);
        assertThat(forwarded.get()).isNotNull();
        assertThat(forwarded.get().getHeader(SecurityConstants.INTERNAL_TOKEN_HEADER)).isNull();
        assertThat(Collections.list(forwarded.get().getHeaders(SecurityConstants.INTERNAL_TOKEN_HEADER))).isEmpty();
        assertThat(Collections.list(forwarded.get().getHeaderNames())).containsExactly("X-Custom");
        assertThat(forwarded.get().getHeader("X-Custom")).isEqualTo("keep");
    }

    @Test
    @DisplayName("前缀剥离过滤器应按配置剥离前缀并正确处理 contextPath 与关闭开关")
    void shouldStripConfiguredPrefixAndHonorToggle() throws Exception {
        MonolithRoutingProperties props = new MonolithRoutingProperties();
        props.setStripPrefixes(List.of("/auth", "custom/"));
        MonolithPrefixStripFilter filter = new MonolithPrefixStripFilter(props);

        MockHttpServletRequest authReq = new MockHttpServletRequest("GET", "/auth/oauth2/token");
        authReq.setServletPath("/auth/oauth2/token");
        AtomicReference<HttpServletRequest> authForwarded = new AtomicReference<>();
        filter.doFilter(authReq, new MockHttpServletResponse(),
                (request, response) -> authForwarded.set((HttpServletRequest) request));
        assertThat(authForwarded.get().getRequestURI()).isEqualTo("/oauth2/token");
        assertThat(authForwarded.get().getServletPath()).isEqualTo("/oauth2/token");

        MockHttpServletRequest ctxReq = new MockHttpServletRequest("GET", "/app/custom");
        ctxReq.setContextPath("/app");
        ctxReq.setServletPath("/custom");
        AtomicReference<HttpServletRequest> ctxForwarded = new AtomicReference<>();
        filter.doFilter(ctxReq, new MockHttpServletResponse(),
                (request, response) -> ctxForwarded.set((HttpServletRequest) request));
        assertThat(ctxForwarded.get().getRequestURI()).isEqualTo("/app/");
        assertThat(ctxForwarded.get().getServletPath()).isEqualTo("/");

        props.setStripPrefixEnabled(false);
        MockHttpServletRequest disabledReq = new MockHttpServletRequest("GET", "/auth/login");
        AtomicReference<HttpServletRequest> disabledForwarded = new AtomicReference<>();
        filter.doFilter(disabledReq, new MockHttpServletResponse(),
                (request, response) -> disabledForwarded.set((HttpServletRequest) request));
        assertThat(disabledForwarded.get()).isSameAs(disabledReq);
    }

    @Test
    @DisplayName("ExcludeNestedSpringBootApplicationsFilter 应只匹配标注了 @SpringBootApplication 的类")
    void shouldMatchOnlySpringBootApplicationAnnotatedClasses() throws Exception {
        ExcludeNestedSpringBootApplicationsFilter typeFilter = new ExcludeNestedSpringBootApplicationsFilter();
        MetadataReaderFactory readerFactory = new CachingMetadataReaderFactory();

        assertThat(typeFilter.match(
                readerFactory.getMetadataReader(DummyBootApp.class.getName()), readerFactory)).isTrue();
        assertThat(typeFilter.match(
                readerFactory.getMetadataReader(PlainComponent.class.getName()), readerFactory)).isFalse();
    }

    @SpringBootApplication
    static class DummyBootApp {
    }

    static class PlainComponent {
    }
}
