package com.eagle.gateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@link InternalPathBlockingFilter} 单元测试。
 */
@DisplayName("InternalPathBlockingFilter")
class InternalPathBlockingFilterTest {

    private final InternalPathBlockingFilter filter = new InternalPathBlockingFilter();

    @Nested
    @DisplayName("拦截外部访问 /internal/**")
    class Block {

        @Test
        @DisplayName("/internal/online-users 应返回 403")
        void blocksDirectInternalPath() throws ServletException, IOException {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/online-users");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            assertEquals(HttpStatus.FORBIDDEN.value(), response.getStatus());
            verify(chain, never()).doFilter(any(), any());
        }

        @Test
        @DisplayName("服务发现路由 /auth/internal/online-users 应返回 403")
        void blocksServicePrefixedInternalPath() throws ServletException, IOException {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth/internal/online-users");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            assertEquals(HttpStatus.FORBIDDEN.value(), response.getStatus());
            verify(chain, never()).doFilter(any(), any());
        }

        @Test
        @DisplayName("大小写变体 /Internal/foo 应被拦截")
        void blocksCaseVariant() throws ServletException, IOException {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/Internal/foo");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            assertEquals(HttpStatus.FORBIDDEN.value(), response.getStatus());
            verify(chain, never()).doFilter(any(), any());
        }

        @Test
        @DisplayName("末尾路径 /system/internal 应被拦截")
        void blocksTrailingInternalSegment() throws ServletException, IOException {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/internal");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            assertEquals(HttpStatus.FORBIDDEN.value(), response.getStatus());
            verify(chain, never()).doFilter(any(), any());
        }

        @Test
        @DisplayName("URL 编码绕过 %2Finternal%2F 应被拦截")
        void blocksEncodedBypass() throws ServletException, IOException {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth%2Finternal%2Fonline-users");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            assertEquals(HttpStatus.FORBIDDEN.value(), response.getStatus());
            verify(chain, never()).doFilter(any(), any());
        }
    }

    @Nested
    @DisplayName("放行非内部路径")
    class Pass {

        @Test
        @DisplayName("/api/users 应转发到链路")
        void passesBusinessPath() throws ServletException, IOException {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            assertEquals(HttpStatus.OK.value(), response.getStatus());
            verify(chain).doFilter(request, response);
        }

        @Test
        @DisplayName("路径含 internal 字串但非路径段不应误判 (/api/external-internal-data)")
        void doesNotMatchPartialWord() throws ServletException, IOException {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/external-internal-data");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            verify(chain).doFilter(request, response);
        }

        @Test
        @DisplayName("放行的外部请求应剥离伪造的 X-Internal-Token 请求头")
        void stripsSpoofedInternalTokenHeader() throws ServletException, IOException {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/me");
            request.addHeader("X-Internal-Token", "spoofed-token");
            request.addHeader("X-Trace", "keep");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(request, response, chain);

            ArgumentCaptor<HttpServletRequest> captor = ArgumentCaptor.forClass(HttpServletRequest.class);
            verify(chain).doFilter(captor.capture(), any());
            HttpServletRequest passed = captor.getValue();
            assertNull(passed.getHeader("X-Internal-Token"));
            assertTrue(Collections.list(passed.getHeaderNames()).stream()
                    .noneMatch("X-Internal-Token"::equalsIgnoreCase));
            assertEquals("keep", passed.getHeader("X-Trace"));
        }
    }

    @Test
    @DisplayName("order 应早于业务路由匹配")
    void orderIsEarly() {
        assertTrue(filter.getOrder() < 0, "实际 order=" + filter.getOrder());
    }

    @Nested
    @DisplayName("safeUrlDecode 深度防御")
    class SafeUrlDecode {

        @Test
        @DisplayName("正常路径解码: %2F → /")
        void decodesValidPath() {
            assertEquals("/auth/internal/x", filter.safeUrlDecode("/auth%2Finternal%2Fx"));
        }

        @Test
        @DisplayName("畸形编码 (%ZZ) 返回原值,不抛异常")
        void malformedReturnsOriginal() {
            String malformed = "/api/users%ZZ";
            assertEquals(malformed, filter.safeUrlDecode(malformed));
        }

        @Test
        @DisplayName("null / 空串透传")
        void nullAndEmptyPassthrough() {
            assertNull(filter.safeUrlDecode(null));
            assertEquals("", filter.safeUrlDecode(""));
        }
    }
}
