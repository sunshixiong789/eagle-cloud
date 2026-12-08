package com.eagle.gateway.filter;

import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.gateway.config.GatewayDynamicGovernanceService;
import com.eagle.gateway.config.GatewayGovernanceProperties;
import com.eagle.gateway.config.GatewayRateLimitProperties;
import com.eagle.gateway.config.GatewayRateLimitProperties.KeyDimension;
import com.eagle.gateway.config.GatewayRateLimitProperties.Rule;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Gateway 租户头校验与限流租户维度隔离")
class GatewayTenantFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("GatewayTenantHeaderFilter 顺序位于 RequestEnrichmentFilter(+5) 与 GatewayIpBlacklistFilter(+8) 之间")
    void shouldOrderGatewayTenantHeaderFilterBetweenEnrichmentAndBlacklist() {
        GatewayTenantHeaderFilter tenantFilter = new GatewayTenantHeaderFilter(objectMapper);
        RequestEnrichmentFilter enrichmentFilter = new RequestEnrichmentFilter((String) null);
        GatewayIpBlacklistFilter blacklistFilter = new GatewayIpBlacklistFilter(
                new GatewayGovernanceProperties(),
                mock(GatewayDynamicGovernanceService.class),
                objectMapper);

        assertThat(tenantFilter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 7);
        assertThat(tenantFilter.getOrder()).isGreaterThan(enrichmentFilter.getOrder());
        assertThat(tenantFilter.getOrder()).isLessThan(blacklistFilter.getOrder());
    }

    @Test
    @DisplayName("GatewayTenantHeaderFilter 多租户关闭放行，开启后拦截非法头返回 400 (17001)")
    void shouldValidateTenantHeaderAccordingToTenantRuntime() throws Exception {
        GatewayTenantHeaderFilter filter = new GatewayTenantHeaderFilter(objectMapper);

        TenantProperties disabledProps = new TenantProperties();
        disabledProps.setEnabled(false);
        TenantRuntime.configureForTest(disabledProps);

        MockHttpServletRequest disabledReq = new MockHttpServletRequest("GET", "/system/users");
        disabledReq.addHeader("X-Tenant-Id", "../bad");
        MockFilterChain disabledChain = new MockFilterChain();
        filter.doFilter(disabledReq, new MockHttpServletResponse(), disabledChain);
        assertThat(disabledChain.getRequest()).isNotNull();

        TenantProperties enabledProps = new TenantProperties();
        enabledProps.setEnabled(true);
        TenantRuntime.configureForTest(enabledProps);

        MockHttpServletRequest validReq = new MockHttpServletRequest("GET", "/system/users");
        validReq.addHeader("X-Tenant-Id", "acme-1");
        MockFilterChain validChain = new MockFilterChain();
        filter.doFilter(validReq, new MockHttpServletResponse(), validChain);
        assertThat(validChain.getRequest()).isNotNull();

        for (String badId : List.of("../bad", TenantContextHolder.ROOT_TENANT_ID)) {
            MockHttpServletRequest badReq = new MockHttpServletRequest("GET", "/system/users");
            badReq.addHeader("X-Tenant-Id", badId);
            MockHttpServletResponse badRes = new MockHttpServletResponse();
            MockFilterChain badChain = new MockFilterChain();
            filter.doFilter(badReq, badRes, badChain);

            assertThat(badChain.getRequest()).isNull();
            assertThat(badRes.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
            JsonNode json = objectMapper.readTree(badRes.getContentAsString());
            assertThat(json.path("status").asInt()).isEqualTo(400);
            assertThat(json.path("errorCode").asInt()).isEqualTo(TenantContextErrorCode.TENANT_ID_INVALID.getCode());
        }
    }

    @Test
    @DisplayName("GatewayRateLimitFilter 多租户关闭时保持原 Redis Key，开启后在非 GLOBAL 维度拼入 t:{tenantId}:")
    void shouldScopeRateLimitKeyByTenantWhenEnabledExceptGlobal() throws Exception {
        GatewayRateLimitProperties props = new GatewayRateLimitProperties();
        Rule ipRule = new Rule();
        ipRule.setName("login");
        ipRule.setPathPrefix("/login");
        ipRule.setDimension(KeyDimension.IP);

        Rule userRule = new Rule();
        userRule.setName("orders");
        userRule.setPathPrefix("/orders");
        userRule.setDimension(KeyDimension.USER);

        Rule apiKeyRule = new Rule();
        apiKeyRule.setName("partner");
        apiKeyRule.setPathPrefix("/partner");
        apiKeyRule.setDimension(KeyDimension.API_KEY);

        Rule globalRule = new Rule();
        globalRule.setName("search");
        globalRule.setPathPrefix("/search");
        globalRule.setDimension(KeyDimension.GLOBAL);

        props.setRules(List.of(ipRule, userRule, apiKeyRule, globalRule));

        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(), anyList(), any(), any(), any(), any()))
                .thenReturn(List.of(1L, 9L));

        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("stringRedisTemplate", redisTemplate);
        GatewayRateLimitFilter filter = new GatewayRateLimitFilter(
                props, bf.getBeanProvider(StringRedisTemplate.class), objectMapper);

        String jwtT1 = bearerJwt("{\"sub\":\"u-42\",\"tenant_id\":\"t1\"}");
        FilterChain chain = mock(FilterChain.class);

        // 1. 多租户关闭时保持原有 Key
        TenantProperties disabledProps = new TenantProperties();
        disabledProps.setEnabled(false);
        TenantRuntime.configureForTest(disabledProps);

        MockHttpServletRequest disabledIpReq = new MockHttpServletRequest("POST", "/login");
        disabledIpReq.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "203.0.113.5");
        disabledIpReq.addHeader(HttpHeaders.AUTHORIZATION, jwtT1);
        filter.doFilter(disabledIpReq, new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:login:203.0.113.5")), any(), any(), any(), any());

        // 2. 多租户开启时 IP / USER / API_KEY 拼入 t:t1:，GLOBAL 保持不变
        TenantProperties enabledProps = new TenantProperties();
        enabledProps.setEnabled(true);
        TenantRuntime.configureForTest(enabledProps);

        MockHttpServletRequest ipReq = new MockHttpServletRequest("POST", "/login");
        ipReq.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "203.0.113.5");
        ipReq.addHeader(HttpHeaders.AUTHORIZATION, jwtT1);
        filter.doFilter(ipReq, new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:login:t:t1:203.0.113.5")), any(), any(), any(), any());

        MockHttpServletRequest userReq = new MockHttpServletRequest("GET", "/orders/list");
        userReq.addHeader(HttpHeaders.AUTHORIZATION, jwtT1);
        filter.doFilter(userReq, new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:orders:t:t1:user:u-42")), any(), any(), any(), any());

        MockHttpServletRequest apiKeyReq = new MockHttpServletRequest("GET", "/partner/data");
        apiKeyReq.addHeader("X-Api-Key", "app-99");
        apiKeyReq.addHeader(HttpHeaders.AUTHORIZATION, jwtT1);
        filter.doFilter(apiKeyReq, new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:partner:t:t1:key:app-99")), any(), any(), any(), any());

        MockHttpServletRequest globalReq = new MockHttpServletRequest("GET", "/search/hot");
        globalReq.addHeader(HttpHeaders.AUTHORIZATION, jwtT1);
        filter.doFilter(globalReq, new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:search:global")), any(), any(), any(), any());

        // 3. 非法 tenant_id 不注入租户前缀
        String invalidTenantJwt = bearerJwt("{\"sub\":\"u-42\",\"tenant_id\":\"../bad\"}");
        MockHttpServletRequest invalidTenantReq = new MockHttpServletRequest("POST", "/login");
        invalidTenantReq.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "198.51.100.7");
        invalidTenantReq.addHeader(HttpHeaders.AUTHORIZATION, invalidTenantJwt);
        filter.doFilter(invalidTenantReq, new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:login:198.51.100.7")), any(), any(), any(), any());
    }

    private static String bearerJwt(String payloadJson) {
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        return "Bearer header." + encoded + ".sig";
    }
}
