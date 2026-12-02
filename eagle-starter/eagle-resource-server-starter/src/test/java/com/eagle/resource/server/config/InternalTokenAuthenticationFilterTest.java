package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.resource.server.properties.ResourceServerProperties;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@link InternalTokenAuthenticationFilter} 单元测试。
 */
@DisplayName("InternalTokenAuthenticationFilter")
class InternalTokenAuthenticationFilterTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("未配置 internal-token 或非 /internal/** 路径时跳过过滤")
    void shouldSkipWhenDisabledOrNonInternalPath() {
        ResourceServerProperties blankProps = new ResourceServerProperties();
        InternalTokenAuthenticationFilter disabledFilter = new InternalTokenAuthenticationFilter(blankProps);

        MockHttpServletRequest internalReq = new MockHttpServletRequest("GET", "/internal/accounts/count");
        internalReq.setServletPath("/internal/accounts/count");
        assertThat(disabledFilter.shouldNotFilter(internalReq)).isTrue();

        ResourceServerProperties enabledProps = new ResourceServerProperties();
        enabledProps.setInternalToken("secret-token");
        InternalTokenAuthenticationFilter enabledFilter = new InternalTokenAuthenticationFilter(enabledProps);

        MockHttpServletRequest publicReq = new MockHttpServletRequest("GET", "/api/users/1");
        publicReq.setServletPath("/api/users/1");
        assertThat(enabledFilter.shouldNotFilter(publicReq)).isTrue();
        assertThat(enabledFilter.shouldNotFilter(internalReq)).isFalse();
    }

    @Test
    @DisplayName("令牌正确时写入 SCOPE_internal 认证并放行")
    void shouldAuthenticateAndProceedWhenTokenMatches() throws Exception {
        ResourceServerProperties props = new ResourceServerProperties();
        props.setInternalToken("secret-token");
        InternalTokenAuthenticationFilter filter = new InternalTokenAuthenticationFilter(props);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/accounts/count");
        request.setServletPath("/internal/accounts/count");
        request.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, "secret-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilterInternal(request, response, chain);

        verify(chain).doFilter(request, response);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities())
                .extracting(a -> a.getAuthority())
                .containsExactly(SecurityConstants.INTERNAL_SCOPE_AUTHORITY);
    }

    @Test
    @DisplayName("令牌缺失或错误时返回 403 并中断请求链")
    void shouldRejectWith403WhenTokenInvalid() throws Exception {
        ResourceServerProperties props = new ResourceServerProperties();
        props.setInternalToken("secret-token");
        InternalTokenAuthenticationFilter filter = new InternalTokenAuthenticationFilter(props);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/accounts/count");
        request.setServletPath("/internal/accounts/count");
        request.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, "wrong-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilterInternal(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("invalid internal service token");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain, never()).doFilter(request, response);
    }
}
