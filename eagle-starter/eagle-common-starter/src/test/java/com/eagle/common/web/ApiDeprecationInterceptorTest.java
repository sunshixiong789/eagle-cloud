package com.eagle.common.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ApiDeprecationInterceptor} 与 {@link ApiGovernanceAutoConfiguration} 单元测试。
 */
@DisplayName("ApiDeprecationInterceptor")
class ApiDeprecationInterceptorTest {

    private final ApiDeprecationInterceptor interceptor = new ApiGovernanceAutoConfiguration().apiDeprecationInterceptor();

    @Test
    @DisplayName("方法级 @ApiDeprecation 自动写入 Deprecation、Sunset 与 Link 响应头")
    void shouldWriteHeadersFromMethodApiDeprecation() throws NoSuchMethodException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerMethod handler = handler(MethodController.class, "legacyEndpoint");

        boolean proceed = interceptor.preHandle(new MockHttpServletRequest(), response, handler);

        assertThat(proceed).isTrue();
        assertThat(response.getHeader(ApiDeprecationInterceptor.HEADER_DEPRECATION)).isEqualTo("true");
        assertThat(response.getHeader(ApiDeprecationInterceptor.HEADER_SUNSET)).isEqualTo("2026-07-01");
        assertThat(response.getHeader(ApiDeprecationInterceptor.HEADER_LINK))
                .isEqualTo("</api/v2/users>; rel=\"successor-version\"");
    }

    @Test
    @DisplayName("类级 @ApiDeprecation 未配 sunset/replacement 时只写 Deprecation: true")
    void shouldWriteOnlyDeprecationWhenOptionalAttributesEmpty() throws NoSuchMethodException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerMethod handler = handler(ClassDeprecatedController.class, "endpoint");

        interceptor.preHandle(new MockHttpServletRequest(), response, handler);

        assertThat(response.getHeader(ApiDeprecationInterceptor.HEADER_DEPRECATION)).isEqualTo("true");
        assertThat(response.getHeader(ApiDeprecationInterceptor.HEADER_SUNSET)).isNull();
        assertThat(response.getHeader(ApiDeprecationInterceptor.HEADER_LINK)).isNull();
    }

    @Test
    @DisplayName("标准 @Deprecated 注解同样写入 Deprecation: true")
    void shouldSupportJavaDeprecatedAnnotation() throws NoSuchMethodException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        HandlerMethod handler = handler(MethodController.class, "javaDeprecatedEndpoint");

        interceptor.preHandle(new MockHttpServletRequest(), response, handler);

        assertThat(response.getHeader(ApiDeprecationInterceptor.HEADER_DEPRECATION)).isEqualTo("true");
    }

    @Test
    @DisplayName("普通接口与非 HandlerMethod 不写入任何弃用响应头")
    void shouldDoNothingForActiveEndpointsOrNonHandlerMethod() throws NoSuchMethodException {
        MockHttpServletResponse activeResponse = new MockHttpServletResponse();
        interceptor.preHandle(new MockHttpServletRequest(), activeResponse, handler(MethodController.class, "activeEndpoint"));
        assertThat(activeResponse.getHeaderNames()).isEmpty();

        MockHttpServletResponse staticResponse = new MockHttpServletResponse();
        interceptor.preHandle(new MockHttpServletRequest(), staticResponse, new Object());
        assertThat(staticResponse.getHeaderNames()).isEmpty();
    }

    private static HandlerMethod handler(Class<?> type, String methodName) throws NoSuchMethodException {
        Method method = type.getDeclaredMethod(methodName);
        Object bean = type.equals(MethodController.class) ? new MethodController() : new ClassDeprecatedController();
        return new HandlerMethod(bean, method);
    }

    static class MethodController {

        @ApiDeprecation(since = "1.2.0", sunset = "2026-07-01", replacement = "/api/v2/users", reason = "请迁移")
        void legacyEndpoint() {}

        @Deprecated
        void javaDeprecatedEndpoint() {}

        void activeEndpoint() {}
    }

    @ApiDeprecation(since = "1.1.0")
    static class ClassDeprecatedController {
        void endpoint() {}
    }
}
