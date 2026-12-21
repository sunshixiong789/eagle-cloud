package com.eagle.system.tenant.application.support;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.system.tenant.query.TenantAvailabilityQuery.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TenantAvailabilityQueryImplTest {
    @Test
    @DisplayName("七天内撤销关闭恢复可写，到期完成后共享锁查询永久关闭")
    void shouldDistinguishReversiblePauseWhenClosingTenant() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        try {
            TenantContextHolder.runAsTenant("sample", () -> {
                var repository = mock(TenantRepository.class);
                var tenant = Tenant.create("sample", "样例", null, null, null, null, null, null);
                when(repository.findByTenantIdForShare("sample")).thenReturn(Optional.of(tenant));
                var query = new TenantAvailabilityQueryImpl(repository);
                var now = LocalDateTime.of(2026, 12, 1, 0, 0);
                tenant.requestClosure(now);
                assertThat(query.lockAndCheck()).isEqualTo(State.PAUSED);
                tenant.cancelClosure(now.plusDays(6));
                assertThat(query.lockAndCheck()).isEqualTo(State.WRITABLE);
                tenant.requestClosure(now.plusDays(7));
                tenant.completeClosure(now.plusDays(14));
                assertThat(query.lockAndCheck()).isEqualTo(State.CLOSED);
            });
        } finally {
            TenantRuntime.reset();
        }
    }
}
