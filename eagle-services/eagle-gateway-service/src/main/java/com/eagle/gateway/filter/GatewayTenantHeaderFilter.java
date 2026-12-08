package com.eagle.gateway.filter;

import com.eagle.common.tenant.TenantHeaderValidationFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 网关多租户请求头格式校验过滤器（Servlet）。
 *
 * <p>order = {@code HIGHEST_PRECEDENCE + 7}（继承自 {@link TenantHeaderValidationFilter}），
 * 位于 {@link RequestEnrichmentFilter}（{@code +5}）之后、{@link GatewayIpBlacklistFilter}（{@code +8}）之前，
 * 在入口阶段拦截非法格式或系统保留字租户头并返回 HTTP 400（{@code 17001}）。
 */
@Component
public class GatewayTenantHeaderFilter extends TenantHeaderValidationFilter {

    @Autowired
    public GatewayTenantHeaderFilter(ObjectMapper objectMapper) {
        super(objectMapper);
    }

    GatewayTenantHeaderFilter() {
        super();
    }
}
