package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.application.support.BlacklistChecker;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.common.dto.ErrorResult;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link LoginRateLimitFilter} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("LoginRateLimitFilter")
class LoginRateLimitFilterTest {

    @Mock
    private LoginAttemptService loginAttemptService;

    @Mock
    private RequestIpResolver requestIpResolver;

    @Mock
    private BlacklistChecker blacklistChecker;

    @Mock
    private FilterChain filterChain;

    private LoginRateLimitProperties properties;
    private ObjectMapper objectMapper;
    private LoginRateLimitFilter filter;

    @BeforeEach
    void setUp() {
        properties = new LoginRateLimitProperties();
        properties.setEnabled(true);
        objectMapper = new ObjectMapper();
        filter = new LoginRateLimitFilter(
                loginAttemptService, properties, requestIpResolver, blacklistChecker, objectMapper);
    }

    @AfterEach
    void tearDown() {
        ClientIpHolder.clear();
    }

    @Nested
    @DisplayName("shouldNotFilter 路由与开关判断")
    class ShouldNotFilter {

        @Test
        @DisplayName("功能关闭时跳过过滤")
        void shouldSkipWhenDisabled() {
            properties.setEnabled(false);
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
            request.setServletPath("/login");

            assertThat(filter.shouldNotFilter(request)).isTrue();
        }

        @Test
        @DisplayName("非 POST 请求跳过过滤")
        void shouldSkipNonPostRequest() {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login");
            request.setServletPath("/login");

            assertThat(filter.shouldNotFilter(request)).isTrue();
        }

        @Test
        @DisplayName("非 /login 路径跳过过滤")
        void shouldSkipNonLoginPath() {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
            request.setServletPath("/oauth2/token");

            assertThat(filter.shouldNotFilter(request)).isTrue();
        }

        @Test
        @DisplayName("开启且为 POST /login 或 POST /login/sms 时执行过滤")
        void shouldFilterPostLoginWhenEnabled() {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
            request.setServletPath("/login");
            assertThat(filter.shouldNotFilter(request)).isFalse();

            MockHttpServletRequest smsRequest = new MockHttpServletRequest("POST", "/login/sms");
            smsRequest.setServletPath("/login/sms");
            assertThat(filter.shouldNotFilter(smsRequest)).isFalse();
        }
    }

    @Nested
    @DisplayName("doFilterInternal 限流与黑名单拦截")
    class DoFilterInternal {

        @Test
        @DisplayName("IP 被限流封禁时返回 429 并终止链路")
        void shouldReturn429WhenIpBlocked() throws Exception {
            ClientIpHolder.set("10.0.0.1");
            when(loginAttemptService.isBlocked("10.0.0.1")).thenReturn(true);

            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
            request.setRequestURI("/login");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilterInternal(request, response, filterChain);

            assertThat(response.getStatus()).isEqualTo(429);
            assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
            ErrorResult body = objectMapper.readValue(response.getContentAsString(), ErrorResult.class);
            assertThat(body.getErrorCode()).isEqualTo(AuthErrorCode.LOGIN_BLOCKED.getCode());
            assertThat(body.getPath()).isEqualTo("/login");
            verify(filterChain, never()).doFilter(request, response);
            verify(requestIpResolver, never()).resolve(request);
        }

        @Test
        @DisplayName("命中黑名单时返回 403 并终止链路")
        void shouldReturn403WhenBlacklisted() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
            request.setRequestURI("/login");
            request.setParameter("username", "alice");
            MockHttpServletResponse response = new MockHttpServletResponse();

            when(requestIpResolver.resolve(request)).thenReturn("203.0.113.10");
            when(loginAttemptService.isBlocked("203.0.113.10")).thenReturn(false);
            doThrow(AuthErrorCode.IP_BLACKLISTED.toForbiddenException())
                    .when(blacklistChecker).checkLogin("alice", null, "203.0.113.10", null);

            filter.doFilterInternal(request, response, filterChain);

            assertThat(response.getStatus()).isEqualTo(403);
            ErrorResult body = objectMapper.readValue(response.getContentAsString(), ErrorResult.class);
            assertThat(body.getErrorCode()).isEqualTo(AuthErrorCode.IP_BLACKLISTED.getCode());
            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("POST /login/sms 按手机号执行黑名单校验并放行合法请求")
        void shouldCheckPhoneBlacklistOnSmsLogin() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login/sms");
            request.setServletPath("/login/sms");
            request.setRequestURI("/login/sms");
            request.setParameter("phone", "13800138000");
            MockHttpServletResponse response = new MockHttpServletResponse();

            when(requestIpResolver.resolve(request)).thenReturn("203.0.113.11");
            when(loginAttemptService.isBlocked("203.0.113.11")).thenReturn(false);

            filter.doFilterInternal(request, response, filterChain);

            org.mockito.Mockito.verify(blacklistChecker)
                    .checkLogin(null, "13800138000", "203.0.113.11", null);
            org.mockito.Mockito.verify(filterChain).doFilter(request, response);
        }

        @Test
        @DisplayName("黑名单权威查询不可用时返回 503 并终止登录")
        void shouldReturn503WhenBlacklistUnavailable() throws Exception {
            var request = new MockHttpServletRequest("POST", "/login");
            var response = new MockHttpServletResponse();
            when(requestIpResolver.resolve(request)).thenReturn("203.0.113.10");
            doThrow(com.eagle.common.exception.codes.CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException())
                    .when(blacklistChecker).checkLogin(null, null, "203.0.113.10", null);
            filter.doFilterInternal(request, response, filterChain);
            assertThat(response.getStatus()).isEqualTo(503);
            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("未命中限流和黑名单时放行至下一过滤器")
        void shouldPassThroughWhenAllowed() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
            request.setParameter("username", "bob");
            MockHttpServletResponse response = new MockHttpServletResponse();

            when(requestIpResolver.resolve(request)).thenReturn("198.51.100.2");
            when(loginAttemptService.isBlocked("198.51.100.2")).thenReturn(false);

            filter.doFilterInternal(request, response, filterChain);

            verify(blacklistChecker).checkLogin("bob", null, "198.51.100.2", null);
            verify(filterChain).doFilter(request, response);
        }
    }
}
