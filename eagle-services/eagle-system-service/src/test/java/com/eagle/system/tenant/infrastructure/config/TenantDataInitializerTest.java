package com.eagle.system.tenant.infrastructure.config;

import com.eagle.system.tenant.command.TenantMembershipCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantDataInitializer 单元测试")
class TenantDataInitializerTest {

    @Mock
    private TenantMembershipCommand tenantMembershipCommand;

    @InjectMocks
    private TenantDataInitializer initializer;

    @Test
    @DisplayName("应用就绪时幂等确保默认租户存在")
    void shouldEnsureDefaultTenantExistsOnReady() {
        initializer.initialize();
        verify(tenantMembershipCommand).ensureDefaultTenantExists();
    }
}
