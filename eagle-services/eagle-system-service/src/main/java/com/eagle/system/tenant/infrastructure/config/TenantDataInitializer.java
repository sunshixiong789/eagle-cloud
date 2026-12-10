package com.eagle.system.tenant.infrastructure.config;

import com.eagle.system.tenant.command.TenantMembershipCommand;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 租户启动期数据初始化器，先于角色/用户初始化器确保平台默认租户主数据就绪。
 */
@Component
@RequiredArgsConstructor
public class TenantDataInitializer {

    private final TenantMembershipCommand tenantMembershipCommand;

    /**
     * 应用就绪时幂等初始化默认租户。
     */
    @Order(0)
    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        tenantMembershipCommand.ensureDefaultTenantExists();
    }
}
