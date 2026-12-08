package com.eagle.common.handler;

import com.eagle.common.dto.ErrorResult;
import com.eagle.common.exception.AppException;
import com.eagle.common.exception.ErrorCode;
import com.eagle.common.observability.RequestIdMdcFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.databind.json.JsonMapper;

import java.util.Locale;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link GlobalExceptionHandler} 状态码映射测试。
 *
 * <p>重点是兜底分支不得吞掉 Spring MVC 自带语义状态码的异常
 * （历史缺陷：缺请求头 / 路径无映射一律返回 500）。
 *
 * @author eagle
 */
@DisplayName("Servlet 全局异常处理器")
class GlobalExceptionHandlerTest {

    private enum TestErrorCode implements ErrorCode {

        RESOURCE_FORBIDDEN(99002, "error.test.forbidden", "无权访问他人的资源");

        private final Meta meta;

        TestErrorCode(int code, String messageKey, String defaultMessage) {
            this.meta = new Meta(code, messageKey, defaultMessage);
        }

        @Override
        public Meta meta() {
            return meta;
        }
    }

    private static final String WITHDRAWALS_PATH = "/withdrawals";
    private static final String REQUEST_ID = "withdrawal-request-42";
    private final StaticMessageSource messages = new StaticMessageSource();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(messages);
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", WITHDRAWALS_PATH);

    @BeforeEach
    void setUpMessages() {
        messages.addMessage("error.test.forbidden", Locale.ENGLISH, "Withdrawal {0} cannot be processed");
        messages.addMessage("error.server.internal_error", Locale.ENGLISH, "Internal error");
        messages.addMessage("error.common.forbidden", Locale.ENGLISH, "Access denied");
        messages.addMessage("error.common.invalid_parameter", Locale.ENGLISH, "Invalid request parameter");
        messages.addMessage("validation.amount.required", Locale.ENGLISH, "Amount is required");
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("typedApplicationErrors")
    @DisplayName("业务异常经过 MVC 返回对应状态、错误码、本地化消息及请求 ID")
    void shouldReturnLocalizedErrorResponseWhenControllerThrowsAppException(
            AppException exception, HttpStatus expectedStatus) throws Exception {
        JsonMapper mapper = JsonMapper.builder().build();
        var mvc = MockMvcBuilders.standaloneSetup(new FailingController(exception))
                .setControllerAdvice(handler)
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .addFilters(new RequestIdMdcFilter())
                .build();

        var response = mvc.perform(get(WITHDRAWALS_PATH).locale(Locale.ENGLISH).header("X-Request-Id", REQUEST_ID))
                .andExpect(status().is(expectedStatus.value()))
                .andExpect(header().string("X-Request-Id", REQUEST_ID))
                .andReturn().getResponse();

        ErrorResult body = mapper.readValue(response.getContentAsByteArray(), ErrorResult.class);
        assertThat(body.getStatus()).isEqualTo(expectedStatus.value());
        assertThat(body.getError()).isEqualTo(expectedStatus.getReasonPhrase());
        assertThat(body.getErrorCode()).isEqualTo(99002);
        assertThat(body.getMessage()).isEqualTo("Withdrawal W42 cannot be processed");
        assertThat(body.getPath()).isEqualTo(WITHDRAWALS_PATH);
        assertThat(body.getRequestId()).isEqualTo(REQUEST_ID);
    }

    static Stream<Arguments> typedApplicationErrors() {
        TestErrorCode error = TestErrorCode.RESOURCE_FORBIDDEN;
        return Stream.of(
                arguments(error.toDomainException("W42"), HttpStatus.BAD_REQUEST),
                arguments(error.toForbiddenException("W42"), HttpStatus.FORBIDDEN),
                arguments(error.toNotFoundException("W42"), HttpStatus.NOT_FOUND),
                arguments(error.toConflictException("W42"), HttpStatus.CONFLICT),
                arguments(error.toServiceException("W42"), HttpStatus.INTERNAL_SERVER_ERROR));
    }

    @Test
    @DisplayName("字段校验错误同时保留本地化文案与普通文案")
    void shouldIncludeEachFieldMessageWhenValidationFails() throws Exception {
        var binding = new BeanPropertyBindingResult(new Object(), "withdrawal");
        binding.addError(new FieldError("withdrawal", "amount", "validation.amount.required"));
        binding.addError(new FieldError("withdrawal", "currency", "Unsupported currency"));
        var exception = new MethodArgumentNotValidException(sampleParameter(), binding);

        ErrorResult body = handler.handleValidationException(exception, request, Locale.ENGLISH);

        assertThat(body.getStatus()).isEqualTo(400);
        assertThat(body.getPath()).isEqualTo(WITHDRAWALS_PATH);
        assertThat(body.getMessage()).isEqualTo("amount: Amount is required; currency: Unsupported currency");
        assertThat(body.getErrorCode()).isNull();
    }

    @Test
    @DisplayName("非法参数使用原始消息，非法状态缺少文案时使用通用本地化消息")
    void shouldKeepUsefulResponseMessageWhenLegacyExceptionMessageIsUntranslatedOrMissing() {
        ErrorResult invalidArgument = handler.handleIllegalArgument(
                new IllegalArgumentException("Invalid currency"), request, Locale.ENGLISH);
        ErrorResult invalidState = handler.handleIllegalState(new IllegalStateException(), request, Locale.ENGLISH);

        assertThat(invalidArgument.getStatus()).isEqualTo(400);
        assertThat(invalidArgument.getMessage()).isEqualTo("Invalid currency");
        assertThat(invalidState.getStatus()).isEqualTo(400);
        assertThat(invalidState.getMessage()).isEqualTo("Internal error");
    }

    @Nested
    @DisplayName("Spring MVC 标准异常按自带状态码返回")
    class BuiltInMvcException {

        @Test
        @DisplayName("缺必填请求头返回 400 并保留请求头名称")
        void shouldReturn400WhenRequiredHeaderMissing() throws Exception {
            ResponseEntity<ErrorResult> response = handler.handleException(
                    new MissingRequestHeaderException("Idempotency-Key", sampleParameter()),
                    request, Locale.CHINA);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().getStatus()).isEqualTo(400);
            assertThat(response.getBody().getMessage()).contains("Idempotency-Key");
        }

        @Test
        @DisplayName("路径无映射返回 404")
        void shouldReturn404WhenNoHandlerMatched() {
            ResponseEntity<ErrorResult> response = handler.handleException(
                    new NoResourceFoundException(HttpMethod.GET,
                            "/admin/rebate-policies", "/admin/rebate-policies"),
                    request, Locale.CHINA);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }

        @Test
        @DisplayName("Web 异常缺少详情时保留 503 状态并使用标准状态说明")
        void shouldUseStatusReasonWhenWebExceptionHasNoDetail() {
            var problem = ProblemDetail.forStatus(HttpStatus.SERVICE_UNAVAILABLE);
            var exception = new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE, problem, null);

            ResponseEntity<ErrorResult> response = handler.handleException(exception, request, Locale.ENGLISH);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().getMessage()).isEqualTo("Service Unavailable");
        }

        @Test
        @DisplayName("路径或查询参数类型不匹配返回 400 并包含参数名")
        void shouldReturn400WhenPathVariableTypeMismatch() throws Exception {
            var exception = new MethodArgumentTypeMismatchException(
                    "None", Long.class, "itemId", sampleParameter(),
                    new NumberFormatException("For input string: \"None\""));

            ErrorResult body = handler.handleTypeMismatch(exception, request, Locale.ENGLISH);

            assertThat(body.getStatus()).isEqualTo(400);
            assertThat(body.getMessage()).isEqualTo("itemId: Invalid request parameter");
        }

        @Test
        @DisplayName("无参数名的类型不匹配返回通用 400 本地化提示")
        void shouldReturn400WhenGenericTypeMismatchWithoutName() {
            var exception = new TypeMismatchException("bad", Long.class);

            ErrorResult body = handler.handleTypeMismatch(exception, request, Locale.ENGLISH);

            assertThat(body.getStatus()).isEqualTo(400);
            assertThat(body.getMessage()).isEqualTo("Invalid request parameter");
        }

        @Test
        @DisplayName("请求体不可读返回 400 且不泄露内部解析细节")
        void shouldReturn400WhenMessageNotReadable() {
            var exception = new HttpMessageNotReadableException(
                    "JSON parse error: Unexpected character",
                    new MockHttpInputMessage("not-json".getBytes()));

            ErrorResult body = handler.handleMessageNotReadable(exception, request, Locale.ENGLISH);

            assertThat(body.getStatus()).isEqualTo(400);
            assertThat(body.getMessage()).isEqualTo("Invalid request parameter");
        }

        @Test
        @DisplayName("未知异常返回 500 和本地化通用文案")
        void shouldReturnLocalizedGenericMessageWhenExceptionIsUnexpected() {
            ResponseEntity<ErrorResult> response =
                    handler.handleException(new RuntimeException("storage I/O failed"), request, Locale.ENGLISH);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().getMessage()).isEqualTo("Internal error");
        }
    }

    @Nested
    @DisplayName("鉴权与越权")
    class Authorization {

        @Test
        @DisplayName("@PreAuthorize 拒绝返回 403")
        void shouldReturn403WhenAuthorizationDenied() {
            ResponseEntity<ErrorResult> response = handler.handleException(
                    new AuthorizationDeniedException("Access Denied", new AuthorizationDecision(false)),
                    request, Locale.ENGLISH);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().getStatus()).isEqualTo(403);
            assertThat(response.getBody().getMessage()).isEqualTo("Access denied");
        }

        @Test
        @DisplayName("业务错误缺少对应语言的翻译时返回错误码的默认文案")
        void shouldReturnErrorCodeDefaultMessageWhenTranslationIsMissing() {
            ErrorResult result = handler.handleForbiddenException(
                    TestErrorCode.RESOURCE_FORBIDDEN.toForbiddenException(), request, Locale.CHINA);

            assertThat(result.getMessage()).isEqualTo("无权访问他人的资源");
        }
    }

    private static MethodParameter sampleParameter() throws NoSuchMethodException {
        return new MethodParameter(Sample.class.getDeclaredMethod("apply", String.class), 0);
    }

    @RestController
    static class FailingController {

        private final AppException exception;

        FailingController(AppException exception) {
            this.exception = exception;
        }

        @GetMapping(WITHDRAWALS_PATH)
        void getWithdrawal() {
            throw exception;
        }
    }

    @SuppressWarnings("unused")
    private static final class Sample {
        void apply(String idempotencyKey) {
        }
    }
}
