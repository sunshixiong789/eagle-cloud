package com.eagle.auth.core.infrastructure.external;

import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.infrastructure.config.SmsProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Slf4j
@Service
public class SmsServiceImpl extends AbstractCachedSmsService {

    private final SmsProperties properties;
    private final RestClient client;

    public SmsServiceImpl(SmsProperties properties, @Qualifier("smsRestClient") RestClient client,
                          SmsCodeStore store) {
        super(store);
        this.properties = properties;
        this.client = client;
    }

    @Override
    protected void doSend(String phone, String code) {
        if (properties.getEndpoint() == null || !properties.getEndpoint().isAbsolute()) {
            throw AuthErrorCode.SMS_SEND_FAILED.toServiceException();
        }
        try {
            var response = client.post()
                    .uri(properties.getEndpoint())
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        if (StringUtils.hasText(properties.getBearerToken())) {
                            headers.setBearerAuth(properties.getBearerToken());
                        }
                    })
                    .body(new SmsMessage(phone, code))
                    .retrieve()
                    .toBodilessEntity();
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw AuthErrorCode.SMS_SEND_FAILED.toServiceException();
            }
        } catch (RestClientException ex) {
            log.warn("短信网关调用失败, exceptionType={}", ex.getClass().getSimpleName());
            throw AuthErrorCode.SMS_SEND_FAILED.toServiceException();
        }
    }

    private record SmsMessage(String phone, String code) {
    }
}
