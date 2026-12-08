package com.eagle.common.tenant;

import com.eagle.common.monolith.MonolithPrefixStripFilter;
import com.eagle.common.monolith.MonolithRoutingProperties;
import com.eagle.common.monolith.MonolithWebAutoConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("TenantHeaderValidationFilter 入口租户头校验")
class TenantHeaderValidationFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("多租户关闭时即使携带非法租户头也直接放行")
    void shouldPassThroughWhenDisabledEvenWithInvalidHeader() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(false);
        TenantRuntime.configureForTest(props);

        TenantHeaderValidationFilter filter = new TenantHeaderValidationFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
        request.addHeader("X-Tenant-Id", "../bad");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    @DisplayName("多租户开启时合法租户头放行，缺失或空白头放行")
    void shouldAllowValidOrAbsentTenantHeaderWhenEnabled() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        TenantHeaderValidationFilter filter = new TenantHeaderValidationFilter(objectMapper);

        MockHttpServletRequest validReq = new MockHttpServletRequest("GET", "/system/users");
        validReq.addHeader("X-Tenant-Id", "acme-1");
        MockHttpServletResponse validRes = new MockHttpServletResponse();
        MockFilterChain validChain = new MockFilterChain();
        filter.doFilter(validReq, validRes, validChain);
        assertThat(validChain.getRequest()).isNotNull();
        assertThat(validRes.getStatus()).isEqualTo(HttpStatus.OK.value());

        MockHttpServletRequest absentReq = new MockHttpServletRequest("GET", "/system/users");
        MockFilterChain absentChain = new MockFilterChain();
        filter.doFilter(absentReq, new MockHttpServletResponse(), absentChain);
        assertThat(absentChain.getRequest()).isNotNull();

        MockHttpServletRequest blankReq = new MockHttpServletRequest("GET", "/system/users");
        blankReq.addHeader("X-Tenant-Id", "   ");
        MockFilterChain blankChain = new MockFilterChain();
        filter.doFilter(blankReq, new MockHttpServletResponse(), blankChain);
        assertThat(blankChain.getRequest()).isNotNull();
    }

    @Test
    @DisplayName("多租户开启时非法或保留字租户头返回 400 JSON 且 errorCode 为 17001")
    void shouldRejectInvalidTenantHeaderWith400JsonWhenEnabled() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        TenantHeaderValidationFilter filter = new TenantHeaderValidationFilter(objectMapper);

        for (String invalidHeader : List.of("../bad", TenantContextHolder.ROOT_TENANT_ID, TenantContextHolder.UNBOUND_TENANT_ID)) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
            request.addHeader("X-Tenant-Id", invalidHeader);
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request, response, chain);

            assertThat(chain.getRequest()).isNull();
            assertThat(response.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
            assertThat(response.getContentType()).startsWith("application/json");
            JsonNode json = objectMapper.readTree(response.getContentAsString());
            assertThat(json.path("status").asInt()).isEqualTo(400);
            assertThat(json.path("errorCode").asInt()).isEqualTo(TenantContextErrorCode.TENANT_ID_INVALID.getCode());
            assertThat(json.path("path").asString()).isEqualTo("/system/users");
        }
    }

    @Test
    @DisplayName("尊重自定义租户请求头名称且顺序紧随 MonolithPrefixStripFilter(+6) 之后")
    void shouldRespectConfiguredHeaderNameAndOrderAfterPrefixStripFilter() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        props.setHeaderName("X-Custom-Tenant");
        TenantRuntime.configureForTest(props);

        TenantHeaderValidationFilter filter = new TenantHeaderValidationFilter(objectMapper);
        MonolithPrefixStripFilter prefixStripFilter = new MonolithPrefixStripFilter(new MonolithRoutingProperties());
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 7);
        assertThat(filter.getOrder()).isGreaterThan(prefixStripFilter.getOrder());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/orders");
        request.addHeader("X-Custom-Tenant", "../bad");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
    }

    @Test
    @DisplayName("MonolithWebAutoConfiguration 仅在 monolith 模式下注册租户头校验过滤器")
    void shouldRegisterInMonolithModeOnly() {
        WebApplicationContextRunner runner = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(MonolithWebAutoConfiguration.class));

        runner.withPropertyValues("eagle.deployment.mode=monolith")
                .run(context -> assertThat(context).hasSingleBean(TenantHeaderValidationFilter.class));

        runner.withPropertyValues("eagle.deployment.mode=microservice")
                .run(context -> assertThat(context).doesNotHaveBean(TenantHeaderValidationFilter.class));
    }
}
