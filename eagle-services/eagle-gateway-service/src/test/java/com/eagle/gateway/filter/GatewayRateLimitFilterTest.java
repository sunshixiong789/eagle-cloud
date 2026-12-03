package com.eagle.gateway.filter;

import com.eagle.gateway.config.GatewayDynamicGovernanceService;
import com.eagle.gateway.config.GatewayGovernanceProperties;
import com.eagle.gateway.config.GatewayRateLimitProperties;
import com.eagle.gateway.config.GatewayRateLimitProperties.KeyDimension;
import com.eagle.gateway.config.GatewayRateLimitProperties.Rule;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.Ordered;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("GatewayRateLimitFilter 边缘令牌桶限流")
class GatewayRateLimitFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private GatewayRateLimitFilter createFilter(GatewayRateLimitProperties props, StringRedisTemplate redisTemplate) {
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        if (redisTemplate != null) {
            bf.addBean("stringRedisTemplate", redisTemplate);
        }
        return new GatewayRateLimitFilter(props, bf.getBeanProvider(StringRedisTemplate.class), objectMapper);
    }

    @Test
    @DisplayName("未超限时放行并写入 X-RateLimit-Remaining 响应头，且优先匹配更具体路径规则")
    void allowsWithinLimitAndMatchesLongestRulePrefix() throws ServletException, IOException {
        GatewayRateLimitProperties props = new GatewayRateLimitProperties();
        Rule loginRule = new Rule();
        loginRule.setName("login");
        loginRule.setPathPrefix("/login");
        loginRule.setCapacity(20);
        loginRule.setRefillRate(5.0);
        props.setRules(List.of(loginRule));

        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(), anyList(), any(), any(), any(), any()))
                .thenReturn(List.of(1L, 19L));

        GatewayRateLimitFilter filter = createFilter(props, redisTemplate);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
        request.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "203.0.113.5");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(redisTemplate).execute(
                ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:login:203.0.113.5")),
                eq("20"),
                eq("5.0"),
                any(),
                any());
        assertThat(response.getHeader(GatewayRateLimitFilter.HEADER_RATE_LIMIT_REMAINING)).isEqualTo("19");
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 15);
    }

    @Test
    @DisplayName("超出限流阈值返回 429 ErrorResult JSON 与 Retry-After")
    void rejectsWith429WhenRateLimitExceeded() throws ServletException, IOException {
        GatewayRateLimitProperties props = new GatewayRateLimitProperties();
        props.setDefaultCapacity(10);
        props.setDefaultRefillRate(0.5);

        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(), anyList(), any(), any(), any(), any()))
                .thenReturn(List.of(0L, 0L));

        GatewayRateLimitFilter filter = createFilter(props, redisTemplate);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        assertThat(response.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(response.getHeader(GatewayRateLimitFilter.HEADER_RATE_LIMIT_REMAINING)).isEqualTo("0");
        assertThat(response.getHeader(GatewayRateLimitFilter.HEADER_RETRY_AFTER)).isEqualTo("2");

        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.path("status").asInt()).isEqualTo(429);
        assertThat(json.path("path").asString()).isEqualTo("/system/users");
        assertThat(json.path("message").asString()).isEqualTo("请求过于频繁，请稍后重试");
    }

    @Test
    @DisplayName("白名单路径与 OPTIONS 预检跳过限流")
    void skipsExcludedPathsAndOptions() throws ServletException, IOException {
        GatewayRateLimitProperties props = new GatewayRateLimitProperties();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        GatewayRateLimitFilter filter = createFilter(props, redisTemplate);

        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(new MockHttpServletRequest("GET", "/actuator/health"), new MockHttpServletResponse(), chain);
        filter.doFilter(new MockHttpServletRequest("OPTIONS", "/login"), new MockHttpServletResponse(), chain);

        verify(redisTemplate, never()).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(), anyList(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Redis 异常时按 failOpen=true 放行，failOpen=false 返回 503")
    void respectsFailOpenAndFailClosedOnRedisFailure() throws ServletException, IOException {
        GatewayRateLimitProperties failOpenProps = new GatewayRateLimitProperties();
        failOpenProps.setFailOpen(true);

        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(), anyList(), any(), any(), any(), any()))
                .thenThrow(new RedisConnectionFailureException("down"));

        GatewayRateLimitFilter openFilter = createFilter(failOpenProps, redisTemplate);
        FilterChain chain = mock(FilterChain.class);
        openFilter.doFilter(new MockHttpServletRequest("GET", "/system/users"), new MockHttpServletResponse(), chain);
        verify(chain).doFilter(any(), any());

        GatewayRateLimitProperties failClosedProps = new GatewayRateLimitProperties();
        failClosedProps.setFailOpen(false);
        GatewayRateLimitFilter closedFilter = createFilter(failClosedProps, redisTemplate);
        MockHttpServletResponse closedResponse = new MockHttpServletResponse();
        FilterChain closedChain = mock(FilterChain.class);

        closedFilter.doFilter(new MockHttpServletRequest("GET", "/system/users"), closedResponse, closedChain);
        verify(closedChain, never()).doFilter(any(), any());
        assertThat(closedResponse.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
    }

    @Test
    @DisplayName("支持 USER / API_KEY / GLOBAL 多维度限流键与匿名回退")
    void supportsUserApiKeyAndGlobalDimensions() throws ServletException, IOException {
        GatewayRateLimitProperties props = new GatewayRateLimitProperties();
        Rule userRule = new Rule();
        userRule.setName("orders");
        userRule.setPathPrefix("/orders");
        userRule.setDimension(KeyDimension.USER);
        Rule keyRule = new Rule();
        keyRule.setName("partner");
        keyRule.setPathPrefix("/partner");
        keyRule.setDimension(KeyDimension.API_KEY);
        Rule globalRule = new Rule();
        globalRule.setName("search");
        globalRule.setPathPrefix("/search");
        globalRule.setDimension(KeyDimension.GLOBAL);
        props.setRules(List.of(userRule, keyRule, globalRule));

        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(), anyList(), any(), any(), any(), any()))
                .thenReturn(List.of(1L, 9L));

        GatewayRateLimitFilter filter = createFilter(props, redisTemplate);
        FilterChain chain = mock(FilterChain.class);

        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"sub\":\"u-42\"}".getBytes(StandardCharsets.UTF_8));
        MockHttpServletRequest userReq = new MockHttpServletRequest("GET", "/orders/list");
        userReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer header." + payload + ".sig");
        filter.doFilter(userReq, new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:orders:user:u-42")), any(), any(), any(), any());

        MockHttpServletRequest anonReq = new MockHttpServletRequest("GET", "/orders/list");
        anonReq.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "198.51.100.2");
        filter.doFilter(anonReq, new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:orders:ip:198.51.100.2")), any(), any(), any(), any());

        MockHttpServletRequest keyReq = new MockHttpServletRequest("GET", "/partner/data");
        keyReq.addHeader("X-Api-Key", "app-99");
        filter.doFilter(keyReq, new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:partner:key:app-99")), any(), any(), any(), any());

        filter.doFilter(new MockHttpServletRequest("GET", "/search/hot"), new MockHttpServletResponse(), chain);
        verify(redisTemplate).execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:search:global")), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Redis 动态限流覆盖优先于静态配置阈值与维度")
    @SuppressWarnings("unchecked")
    void appliesDynamicGovernanceRateLimitOverride() throws ServletException, IOException {
        GatewayRateLimitProperties props = new GatewayRateLimitProperties();
        Rule loginRule = new Rule();
        loginRule.setName("login");
        loginRule.setPathPrefix("/login");
        loginRule.setCapacity(20);
        loginRule.setRefillRate(5.0);
        props.setRules(List.of(loginRule));

        GatewayGovernanceProperties govProps = new GatewayGovernanceProperties();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(hashOps.entries(govProps.getRateLimitOverridesKey())).thenReturn(Map.of(
                "login", "{\"capacity\":3,\"refillRate\":1.5,\"dimension\":\"GLOBAL\"}"));
        when(redisTemplate.execute(ArgumentMatchers.<RedisScript<List<Long>>>notNull(), anyList(), any(), any(), any(), any()))
                .thenReturn(List.of(1L, 2L));

        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("stringRedisTemplate", redisTemplate);
        GatewayDynamicGovernanceService govService = new GatewayDynamicGovernanceService(
                govProps, bf.getBeanProvider(StringRedisTemplate.class), objectMapper);
        bf.addBean("gatewayDynamicGovernanceService", govService);

        GatewayRateLimitFilter filter = new GatewayRateLimitFilter(
                props,
                bf.getBeanProvider(StringRedisTemplate.class),
                objectMapper,
                bf.getBeanProvider(GatewayDynamicGovernanceService.class));

        filter.doFilter(new MockHttpServletRequest("POST", "/login"), new MockHttpServletResponse(), mock(FilterChain.class));

        verify(redisTemplate).execute(
                ArgumentMatchers.<RedisScript<List<Long>>>notNull(),
                eq(List.of("gateway:rl:login:global")),
                eq("3"),
                eq("1.5"),
                any(),
                any());
    }
}
