package com.eagle.system.base.infrastructure.config;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.atomic.AtomicLong;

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
    @DisplayName("同秒两次拒绝只告警一次，跨秒重置请求计数和告警，异步释放不重复扣减")
    void shouldResetWarningAndBudgetWhenWindowAdvances() throws Exception {
        var now = new AtomicLong(42);
        var limits = new TenantTrafficLimits();
        limits.setConcurrent(1);
        limits.setRequestsPerSecond(1);
        limits.setExports(1);
        var guard = new TenantTrafficInterceptor(limits, JsonMapper.builder().build(), now::get);
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        var logger = (Logger) LoggerFactory.getLogger(TenantTrafficInterceptor.class);
        var warnings = new ListAppender<ILoggingEvent>();
        warnings.start();
        logger.addAppender(warnings);
        try {
            TenantContextHolder.setTenantId("red");
            var first = new MockHttpServletRequest("GET", "/files/export");
            assertThat(guard.preHandle(first, new MockHttpServletResponse(), this)).isTrue();
            for (int i = 0; i < 2; i++) {
                var response = new MockHttpServletResponse();
                assertThat(guard.preHandle(new MockHttpServletRequest(), response, this)).isFalse();
                assertThat(response.getStatus()).isEqualTo(429);
                assertThat(response.getHeader("Retry-After")).isEqualTo("1");
            }
            assertThat(warnings.list).hasSize(1);
            TenantContextHolder.setTenantId("blue");
            var other = new MockHttpServletRequest();
            assertThat(guard.preHandle(other, new MockHttpServletResponse(), this)).isTrue();
            guard.afterCompletion(other, new MockHttpServletResponse(), this, null);

            TenantContextHolder.setTenantId("red");
            now.incrementAndGet();
            // 跨秒仍有在途请求，拒绝时应再次告警，但不能消耗新窗口的请求次数。
            assertThat(guard.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), this)).isFalse();
            assertThat(warnings.list).hasSize(2).allSatisfy(event ->
                    assertThat(event.getFormattedMessage()).contains("tenant=red"));
            guard.afterConcurrentHandlingStarted(first, new MockHttpServletResponse(), this);
            guard.afterCompletion(first, new MockHttpServletResponse(), this, null);
            var next = new MockHttpServletRequest("GET", "/files/export");
            assertThat(guard.preHandle(next, new MockHttpServletResponse(), this)).isTrue();
            guard.afterCompletion(next, new MockHttpServletResponse(), this, null);
            assertThat(guard.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), this)).isFalse();
            assertThat(warnings.list).hasSize(2);
        } finally {
            logger.detachAppender(warnings);
            warnings.stop();
            TenantContextHolder.clear();
            TenantRuntime.reset();
        }
    }

    @Test
    @DisplayName("异常结束释放在途额度，同一秒重试受限且返回 429")
    void shouldReleaseOnceWhenRequestFails() throws Exception {
        var limits = new TenantTrafficLimits();
        limits.setConcurrent(1);
        limits.setRequestsPerSecond(1);
        var guard = new TenantTrafficInterceptor(limits, JsonMapper.builder().build(), () -> 42L);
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
        var guard = new TenantTrafficInterceptor(limits, JsonMapper.builder().build(), () -> 42L);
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
