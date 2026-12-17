package com.eagle.system.base.infrastructure.config;

import jakarta.validation.constraints.Min;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** 单实例单租户的请求上限。 */
@Data
@Validated
@ConfigurationProperties("eagle.tenant.traffic")
public class TenantTrafficLimits {
    @Min(1)
    private int requestsPerSecond = 100;
    @Min(1)
    private int concurrent = 12;
    @Min(1)
    private int exports = 2;
}
