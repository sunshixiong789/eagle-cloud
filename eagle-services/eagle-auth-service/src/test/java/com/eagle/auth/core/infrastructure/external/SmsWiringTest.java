package com.eagle.auth.core.infrastructure.external;

import com.eagle.auth.core.infrastructure.config.SmsClientConfig;
import com.eagle.auth.core.infrastructure.config.SmsProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("短信链路 Spring 装配")
class SmsWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SmsClientConfig.class, SmsProperties.class, SmsServiceImpl.class);

    @Test
    @DisplayName("短信网关未配置也能启动，并使用专用 RestClient")
    void shouldWireSmsServiceWithoutGateway() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(SmsServiceImpl.class);
            assertThat(context.getBean("smsRestClient")).isInstanceOf(RestClient.class);
            assertThat(context.getBean(SmsProperties.class).getEndpoint()).isNull();
        });
    }
}
