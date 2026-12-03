package com.eagle.auth.core.infrastructure.config;

import jakarta.validation.constraints.AssertTrue;
import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.time.Duration;

@Getter
@Setter
@Component
@Validated
@ConfigurationProperties(prefix = "eagle.message.sms")
public class SmsProperties {

    private @Nullable URI endpoint;
    private @Nullable String bearerToken;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration readTimeout = Duration.ofSeconds(10);

    @AssertTrue(message = "短信网关地址必须是绝对 HTTP(S) URL")
    public boolean isEndpointValid() {
        return endpoint == null || endpoint.toString().isEmpty()
                || (endpoint.getHost() != null
                && ("http".equalsIgnoreCase(endpoint.getScheme()) || "https".equalsIgnoreCase(endpoint.getScheme())));
    }
}
