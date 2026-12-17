package com.eagle.auth.core.infrastructure.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("RequestIpResolver")
class RequestIpResolverTest {

    private RequestIpResolver resolver;

    @BeforeEach
    void setUp() {
        TrustedProxyProperties props = new TrustedProxyProperties();
        props.setTrustedProxies(List.of("127.0.0.0/8", "10.0.0.0/8"));
        resolver = new RequestIpResolver(props);
        resolver.init();
    }

    @Test
    @DisplayName("直连时应忽略 XFF")
    void directConnectIgnoresXff() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("203.0.113.5");
        req.addHeader("X-Forwarded-For", "1.2.3.4, 5.6.7.8");
        assertEquals("203.0.113.5", resolver.resolve(req));
    }

    @Test
    @DisplayName("可信代理应使用 XFF")
    void trustedProxyUsesXff() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.5");
        req.addHeader("X-Forwarded-For", "203.0.113.5, 10.0.0.99");
        // 反向遍历：10.0.0.99 是可信代理 → 跳过；203.0.113.5 是真实客户端
        assertEquals("203.0.113.5", resolver.resolve(req));
    }

    @Test
    @DisplayName("无 XFF 时应使用 remoteAddr")
    void noXff() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.5");
        assertEquals("10.0.0.5", resolver.resolve(req));
    }

    @Test
    @DisplayName("应忽略攻击者注入的 XFF")
    void attackerInjectedXff() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.1");
        // 攻击者尝试构造一个看起来内网的 IP
        req.addHeader("X-Forwarded-For", "10.0.0.99");
        assertEquals("198.51.100.1", resolver.resolve(req));
    }

    @Test
    @DisplayName("应正确处理 IPv6 回环地址")
    void ipv6Loopback() {
        TrustedProxyProperties props = new TrustedProxyProperties();
        props.setTrustedProxies(List.of("::1/128"));
        RequestIpResolver r = new RequestIpResolver(props);
        r.init();

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("::1");
        req.addHeader("X-Forwarded-For", "203.0.113.5");
        assertEquals("203.0.113.5", r.resolve(req));
    }

    @Test
    @DisplayName("精确代理地址和空跳解析正确，非法前缀不应扩大信任范围")
    void shouldKeepDirectClientWhenProxyConfigurationIsInvalid() {
        var props = new TrustedProxyProperties();
        props.setTrustedProxies(List.of("192.0.2.1", "10.0.0.0/33", "10.0.0.0/-1", "::1/128"));
        var check = new RequestIpResolver(props);
        check.init();
        var req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.4");
        req.addHeader("X-Forwarded-For", "203.0.113.42, ,192.0.2.1");
        assertEquals("10.0.0.4", check.resolve(req));
        req.setRemoteAddr("192.0.2.1");
        assertEquals("203.0.113.42", check.resolve(req));
        req.removeHeader("X-Forwarded-For");
        req.addHeader("X-Forwarded-For", "192.0.2.1, ::1");
        assertEquals("192.0.2.1", check.resolve(req));
        req.removeHeader("X-Forwarded-For");
        req.addHeader("X-Forwarded-For", "  ");
        assertEquals("192.0.2.1", check.resolve(req));
    }
}
