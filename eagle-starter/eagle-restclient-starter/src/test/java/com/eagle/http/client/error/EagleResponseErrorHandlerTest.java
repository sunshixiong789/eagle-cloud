package com.eagle.http.client.error;

import com.eagle.common.exception.ConflictException;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.exception.ServiceException;
import com.eagle.common.exception.codes.ExternalErrorCode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link EagleResponseErrorHandler} 单元测试。
 *
 * <p>验证：RestClient 下游 HTTP 错误 → 正确类型的 AppException，
 * 且 message 从 ErrorResult JSON 提取。
 *
 * @author eagle
 */
class EagleResponseErrorHandlerTest {

    private static final URI URL = URI.create("http://eagle-inventory-server/api/items/1");

    private final EagleResponseErrorHandler handler = new EagleResponseErrorHandler(new ObjectMapper());

    private MockClientHttpResponse response(int status, String body) {
        byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        return new MockClientHttpResponse(bytes, status);
    }

    @Nested
    @DisplayName("下游返回标准 ErrorResult JSON")
    class WithValidErrorResultBody {

        @Test
        @DisplayName("404 → NotFoundException，message 从 JSON 提取")
        void shouldReturnNotFoundExceptionWith404() {
            String body = """
                    {"status":404,"message":"用户不存在","errorCode":10001,"path":"/api/users/99"}
                    """;

            Exception ex = assertThrows(Exception.class,
                    () -> handler.handleError(URL, HttpMethod.GET, response(404, body)));

            assertInstanceOf(NotFoundException.class, ex);
            assertEquals(ExternalErrorCode.EXTERNAL_SERVICE_DETAIL,
                    ((NotFoundException) ex).getErrorCode());
            assertEquals("用户不存在", ((NotFoundException) ex).getMessageArgs()[0]);
        }

        @Test
        @DisplayName("400 → DomainException，message 从 JSON 提取")
        void shouldReturnDomainExceptionWith400() {
            String body = """
                    {"status":400,"message":"订单金额不能为负数","errorCode":30001}
                    """;

            Exception ex = assertThrows(Exception.class,
                    () -> handler.handleError(URL, HttpMethod.POST, response(400, body)));

            assertInstanceOf(DomainException.class, ex);
            assertEquals("订单金额不能为负数", ((DomainException) ex).getMessageArgs()[0]);
        }

        @Test
        @DisplayName("409 → ConflictException，message 从 JSON 提取")
        void shouldReturnConflictExceptionWith409() {
            String body = """
                    {"status":409,"message":"客户端 ID 已存在","errorCode":15001}
                    """;

            Exception ex = assertThrows(Exception.class,
                    () -> handler.handleError(URL, HttpMethod.PUT, response(409, body)));

            assertInstanceOf(ConflictException.class, ex);
            assertEquals("客户端 ID 已存在", ((ConflictException) ex).getMessageArgs()[0]);
        }

        @ParameterizedTest
        @ValueSource(ints = {401, 403, 429, 500, 599})
        @DisplayName("其他下游 4xx 或 5xx 返回 ServiceException 并保留标准响应中的消息")
        void shouldReturnServiceExceptionWhenThereIsNoDedicatedStatusMapping(int status) {
            String body = """
                    {"status":%d,"message":"下游服务拒绝本次请求","errorCode":50001}
                    """.formatted(status);

            assertThatExceptionOfType(ServiceException.class)
                    .isThrownBy(() -> handler.handleError(URL, HttpMethod.GET, response(status, body)))
                    .satisfies(ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo(ExternalErrorCode.EXTERNAL_SERVICE_DETAIL);
                        assertThat(ex.getMessageArgs()).containsExactly("下游服务拒绝本次请求");
                    });
        }
    }

    @Nested
    @DisplayName("body 异常或缺失时的降级行为")
    class Fallback {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" \r\n\t"})
        @DisplayName("响应体缺失或全为空白时使用 HTTP 状态码文案")
        void shouldFallbackToHttpStatusWhenBodyIsEmptyOrBlank(String body) {
            assertThatExceptionOfType(NotFoundException.class)
                    .isThrownBy(() -> handler.handleError(URL, HttpMethod.GET, response(404, body)))
                    .satisfies(ex -> assertThat(ex.getMessageArgs()).containsExactly("HTTP 404"));
        }

        @Test
        @DisplayName("body 为非 JSON → 使用原始 body 文本")
        void shouldUseRawBodyWhenNotJson() {
            String htmlBody = "<html><body>503 Service Unavailable</body></html>";

            Exception ex = assertThrows(Exception.class,
                    () -> handler.handleError(URL, HttpMethod.GET, response(503, htmlBody)));

            assertInstanceOf(ServiceException.class, ex);
            assertEquals(htmlBody, ((ServiceException) ex).getMessageArgs()[0]);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "{\"status\":500}",
                "{\"status\":500,\"message\":null}",
                "{\"status\":500,\"message\":\" \"}",
                "{\"status\":500,\"message\":"
        })
        @DisplayName("JSON 缺少可用消息或无法解析时保留原始响应体")
        void shouldUseRawBodyWhenJsonHasNoUsableMessage(String body) {
            assertThatExceptionOfType(ServiceException.class)
                    .isThrownBy(() -> handler.handleError(URL, HttpMethod.GET, response(500, body)))
                    .satisfies(ex -> assertThat(ex.getMessageArgs()).containsExactly(body));
        }

        @Test
        @DisplayName("原始响应体在 200 字符时保持完整，超过边界时只保留前 200 字符")
        void shouldTruncateRawBodyWhenItExceedsTwoHundredCharacters() {
            String prefix = "失败".repeat(100);

            assertThatExceptionOfType(ServiceException.class)
                    .isThrownBy(() -> handler.handleError(URL, HttpMethod.GET, response(500, prefix)))
                    .satisfies(ex -> assertThat(ex.getMessageArgs()).containsExactly(prefix));
            assertThatExceptionOfType(ServiceException.class)
                    .isThrownBy(() -> handler.handleError(URL, HttpMethod.GET, response(500, prefix + "尾")))
                    .satisfies(ex -> assertThat(ex.getMessageArgs()).containsExactly(prefix + "..."));
        }
    }

    @Nested
    @DisplayName("RestClient ErrorHandler 契约适配")
    class ErrorHandlerContract {

        @Test
        @DisplayName("仅 4xx 和 5xx 被识别为下游错误")
        void shouldDetectErrorStatusCode() {
            assertFalse(handler.isError(HttpStatus.CONTINUE));
            assertFalse(handler.isError(HttpStatus.OK));
            assertFalse(handler.isError(HttpStatus.FOUND));
            assertTrue(handler.isError(HttpStatus.BAD_REQUEST));
            assertTrue(handler.isError(HttpStatus.NOT_FOUND));
            assertTrue(handler.isError(HttpStatus.INTERNAL_SERVER_ERROR));
        }

        @Test
        @DisplayName("handle(HttpRequest, ClientHttpResponse) 委托至 handleError")
        void shouldDelegateHandleToHandleError() {
            MockClientHttpRequest request = new MockClientHttpRequest(HttpMethod.GET, URL);
            String body = """
                    {"status":404,"message":"记录不存在","errorCode":10001}
                    """;

            NotFoundException ex = assertThrows(NotFoundException.class,
                    () -> handler.handle(request, response(404, body)));

            assertEquals("记录不存在", ex.getMessageArgs()[0]);
        }
    }
}
