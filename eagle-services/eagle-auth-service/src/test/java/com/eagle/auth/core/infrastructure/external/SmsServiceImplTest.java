package com.eagle.auth.core.infrastructure.external;

import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.infrastructure.config.SmsProperties;
import com.eagle.common.exception.ServiceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class SmsServiceImplTest {

    private static final String PHONE = "13800138000";
    private static final String ENDPOINT = "https://notifications.example.org/sms";

    private final RestClient.Builder clientBuilder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(clientBuilder).build();

    @Test
    @DisplayName("发送验证码时通过通用 HTTP 网关下发真实生成的一次性验证码")
    void shouldSendGeneratedCodeToConfiguredEndpoint() {
        SmsProperties properties = new SmsProperties();
        properties.setEndpoint(URI.create(ENDPOINT));
        properties.setBearerToken("test-token");
        SmsServiceImpl service = new SmsServiceImpl(properties, clientBuilder.build(), new FakeSmsCodeStore());
        AtomicReference<String> delivered = new AtomicReference<>();

        server.expect(requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"phone\":\"13800138000\"}"))
                .andRespond(request -> {
                    var sent = (MockClientHttpRequest) request;
                    String body = sent.getBodyAsString(StandardCharsets.UTF_8);
                    String code = new ObjectMapper().readTree(body).path("code").asString();
                    assertThat(code).matches("[0-9]{6}");
                    delivered.set(code);
                    return withStatus(HttpStatus.ACCEPTED).createResponse(request);
                });

        service.sendCode(PHONE);

        assertThat(service.verifyCode(PHONE, delivered.get())).isTrue();
        assertThat(service.verifyCode(PHONE, delivered.get())).isFalse();
        server.verify();
    }

    @Test
    @DisplayName("未配置短信网关时发送失败，固定验证码无法验证")
    void shouldRejectDeliveryWithoutConfiguredEndpoint() {
        SmsServiceImpl service = new SmsServiceImpl(new SmsProperties(), clientBuilder.build(), new FakeSmsCodeStore());

        assertSendFailed(service);
        assertThat(service.verifyCode(PHONE, "123456")).isFalse();
        server.verify();
    }

    @Test
    @DisplayName("网关失败后允许发起新的短信请求")
    void shouldAllowRetryAfterGatewayFailure() {
        SmsProperties properties = new SmsProperties();
        properties.setEndpoint(URI.create(ENDPOINT));
        SmsServiceImpl service = new SmsServiceImpl(properties, clientBuilder.build(), new FakeSmsCodeStore());
        server.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        server.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.NO_CONTENT));

        assertSendFailed(service);
        service.sendCode(PHONE);

        server.verify();
    }

    private void assertSendFailed(SmsServiceImpl service) {
        assertThatThrownBy(() -> service.sendCode(PHONE))
                .isInstanceOfSatisfying(ServiceException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.SMS_SEND_FAILED));
    }
}
