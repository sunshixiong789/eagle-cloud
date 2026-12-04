package com.eagle.common.observability;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Servlet 请求 ID 过滤器")
class RequestIdMdcFilterTest {

    private final RequestIdMdcFilter filter = new RequestIdMdcFilter();
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    @DisplayName("请求头缺失或空白时生成同一个 UUID 供响应头与下游日志使用")
    void shouldGenerateRequestIdWhenHeaderIsMissingOrBlank(String headerValue) throws Exception {
        if (headerValue != null) {
            request.addHeader("X-Request-Id", headerValue);
        }

        var requestIdsInChain = new ArrayList<String>();
        filter.doFilter(request, response, (req, res) -> requestIdsInChain.add(MDC.get("requestId")));

        String requestId = response.getHeader("X-Request-Id");
        assertThat(requestId).isNotBlank();
        assertThat(UUID.fromString(requestId).toString()).isEqualTo(requestId);
        assertThat(requestIdsInChain).containsExactly(requestId);
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    @DisplayName("下游抛出异常时保留响应头并清理 MDC 中的请求 ID")
    void shouldClearRequestIdWhenDownstreamFails() {
        request.addHeader("X-Request-Id", "upstream-request-42");
        var failure = new IOException("write failed");

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            assertThat(MDC.get("requestId")).isEqualTo("upstream-request-42");
            throw failure;
        })).isSameAs(failure);

        assertThat(response.getHeader("X-Request-Id")).isEqualTo("upstream-request-42");
        assertThat(MDC.get("requestId")).isNull();
    }
}
