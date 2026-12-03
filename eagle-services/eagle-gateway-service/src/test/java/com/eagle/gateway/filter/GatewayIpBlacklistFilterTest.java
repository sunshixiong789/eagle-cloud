package com.eagle.gateway.filter;

import com.eagle.gateway.config.GatewayDynamicGovernanceService;
import com.eagle.gateway.config.GatewayGovernanceProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@link GatewayIpBlacklistFilter} 单元测试。
 */
@DisplayName("GatewayIpBlacklistFilter")
class GatewayIpBlacklistFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private GatewayIpBlacklistFilter createFilter(List<String> blockedIps) {
        GatewayGovernanceProperties props = new GatewayGovernanceProperties();
        props.setRedisEnabled(false);
        props.setBlockedIps(blockedIps);
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        GatewayDynamicGovernanceService governanceService = new GatewayDynamicGovernanceService(
                props, bf.getBeanProvider(StringRedisTemplate.class), objectMapper);
        return new GatewayIpBlacklistFilter(props, governanceService, objectMapper);
    }

    @Test
    @DisplayName("命中黑名单 IP 返回 403 ErrorResult JSON 且中断链路")
    void blocksBlacklistedIpWith403ErrorResult() throws ServletException, IOException {
        GatewayIpBlacklistFilter filter = createFilter(List.of("198.51.100.8"));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
        request.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "198.51.100.8");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.path("status").asInt()).isEqualTo(403);
        assertThat(json.path("path").asString()).isEqualTo("/system/users");
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 8);
    }

    @Test
    @DisplayName("正常 IP、豁免路径与 OPTIONS 预检直接放行")
    void allowsCleanIpExcludedPathsAndOptions() throws ServletException, IOException {
        GatewayIpBlacklistFilter filter = createFilter(List.of("198.51.100.8"));
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletRequest normalReq = new MockHttpServletRequest("GET", "/system/users");
        normalReq.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "203.0.113.1");
        filter.doFilter(normalReq, new MockHttpServletResponse(), chain);

        MockHttpServletRequest actuatorReq = new MockHttpServletRequest("GET", "/actuator/health");
        actuatorReq.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "198.51.100.8");
        filter.doFilter(actuatorReq, new MockHttpServletResponse(), chain);

        MockHttpServletRequest optionsReq = new MockHttpServletRequest("OPTIONS", "/system/users");
        optionsReq.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "198.51.100.8");
        filter.doFilter(optionsReq, new MockHttpServletResponse(), chain);

        verify(chain, org.mockito.Mockito.times(3)).doFilter(any(), any());
    }
}
