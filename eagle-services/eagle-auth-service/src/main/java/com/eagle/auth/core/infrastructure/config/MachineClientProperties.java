package com.eagle.auth.core.infrastructure.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Getter
@Setter
@Validated
@Component
@ConfigurationProperties(prefix = "eagle.oauth.machine-clients")
public class MachineClientProperties {

    @NotBlank
    private String authToSystemSecret = "";

    @NotBlank
    private String systemToAuthSecret = "";
}
