package com.eagle.resilience.handler;

import com.eagle.common.dto.ErrorResult;
import com.eagle.common.exception.codes.CommonErrorCode;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link RateLimitExceptionHandler} 单元测试。
 */
@DisplayName("RateLimitExceptionHandler 429 响应映射")
class RateLimitExceptionHandlerTest {

    @Test
    @DisplayName("QPS 限流与 Bulkhead 满载均返回 429 ErrorResult 及国际化消息")
    void shouldMapRateLimitAndBulkheadExceptionsTo429ErrorResult() {
        MessageSource messageSource = mock(MessageSource.class);
        CommonErrorCode code = CommonErrorCode.TOO_MANY_REQUESTS;
        when(messageSource.getMessage(code.getMessageKey(), null, code.getDefaultMessage(), Locale.SIMPLIFIED_CHINESE))
                .thenReturn("请求过于频繁，请稍后重试");

        RateLimitExceptionHandler handler = new RateLimitExceptionHandler(messageSource);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");

        RateLimiter limiter = RateLimiter.of("test-rl", RateLimiterConfig.ofDefaults());
        RequestNotPermitted rlEx = RequestNotPermitted.createRequestNotPermitted(limiter);
        ErrorResult rlResult = handler.handleRequestNotPermitted(rlEx, request, Locale.SIMPLIFIED_CHINESE);

        assertThat(rlResult.getStatus()).isEqualTo(429);
        assertThat(rlResult.getErrorCode()).isEqualTo(code.getCode());
        assertThat(rlResult.getMessage()).isEqualTo("请求过于频繁，请稍后重试");
        assertThat(rlResult.getPath()).isEqualTo("/api/orders");

        Bulkhead bulkhead = Bulkhead.of("test-bh", BulkheadConfig.ofDefaults());
        BulkheadFullException bhEx = BulkheadFullException.createBulkheadFullException(bulkhead);
        ErrorResult bhResult = handler.handleBulkheadFull(bhEx, request, Locale.SIMPLIFIED_CHINESE);

        assertThat(bhResult.getStatus()).isEqualTo(429);
        assertThat(bhResult.getErrorCode()).isEqualTo(code.getCode());
        assertThat(bhResult.getPath()).isEqualTo("/api/orders");
    }
}
