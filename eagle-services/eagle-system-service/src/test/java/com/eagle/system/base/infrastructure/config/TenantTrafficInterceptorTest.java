package com.eagle.system.base.infrastructure.config;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class TenantTrafficInterceptorTest {

    @Test
    @DisplayName("突发、在途和导出预算分别限制并按租户隔离")
    void shouldProtectOtherTenantsWhenOneSaturates() {
        var limits = new TenantTrafficLimits();
        limits.setRequestsPerSecond(3);
        limits.setConcurrent(2);
        limits.setExports(1);
        var guard = new TenantTrafficInterceptor(limits, JsonMapper.builder().build());
        assertThat(guard.acquire("red", true, 1)).isTrue();
        assertThat(guard.acquire("red", true, 1)).isFalse();
        assertThat(guard.acquire("red", false, 1)).isTrue();
        assertThat(guard.acquire("red", false, 2)).isFalse();
        assertThat(guard.acquire("blue", true, 2)).isTrue();
    }

    @Test
    @DisplayName("异常结束释放在途额度，同一秒重试受限且返回 429")
    void shouldReleaseOnceWhenRequestFails() throws Exception {
        var limits = new TenantTrafficLimits();
        limits.setConcurrent(1);
        limits.setRequestsPerSecond(1);
        var guard = new TenantTrafficInterceptor(limits, JsonMapper.builder().build());
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        var request = new MockHttpServletRequest("GET", "/members/export");
        var response = new MockHttpServletResponse();
        try {
            TenantContextHolder.setTenantId("red");
            assertThat(guard.preHandle(request, response, this)).isTrue();
            assertThat(guard.preHandle(new MockHttpServletRequest(), response, this)).isFalse();
            assertThat(response.getStatus()).isEqualTo(429);
            guard.afterCompletion(request, response, this, new IllegalStateException());
            guard.afterCompletion(request, response, this, null);
            assertThat(guard.acquire("red", true, Long.MAX_VALUE)).isTrue();
            assertThat(guard.acquire("red", false, Long.MAX_VALUE)).isFalse();
        } finally {
            TenantContextHolder.clear();
            TenantRuntime.reset();
        }
    }

    @Test
    @DisplayName("成员、文件和日志导出共用租户在途预算，释放后可继续")
    void shouldLimitAllExportsWhenAnotherEndpointIsBusy() throws Exception {
        var limits = new TenantTrafficLimits();
        limits.setExports(1);
        var guard = new TenantTrafficInterceptor(limits, JsonMapper.builder().build());
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        var request = new MockHttpServletRequest("GET", "/files/export");
        var response = new MockHttpServletResponse();
        try {
            TenantContextHolder.setTenantId("red");
            assertThat(guard.preHandle(request, response, this)).isTrue();
            assertThat(guard.preHandle(new MockHttpServletRequest("GET", "/members/export"), response, this)).isFalse();
            assertThat(guard.preHandle(new MockHttpServletRequest("GET", "/logs/export"), response, this)).isFalse();
            guard.afterCompletion(request, response, this, null);
            assertThat(guard.preHandle(new MockHttpServletRequest("GET", "/logs/export"), response, this)).isTrue();
        } finally {
            TenantContextHolder.clear();
            TenantRuntime.reset();
        }
    }
}
