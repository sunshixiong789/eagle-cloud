package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.common.exception.NotFoundException;
import com.eagle.system.userrole.domain.model.enums.UserErrorCode;
import com.eagle.system.userrole.domain.port.AccountLifecyclePort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantAccountLifecycleAdapterTest {

    private final AccountLifecyclePort lifecycle = mock(AccountLifecyclePort.class);
    private final TenantAccountLifecycleAdapter adapter = new TenantAccountLifecycleAdapter(lifecycle);

    @Test
    @DisplayName("账号已注销时沿用用户不存在错误，禁止恢复成员")
    void shouldRejectMembershipWhenDeletionRecorded() {
        when(lifecycle.lockAndCheckDeleted(42L)).thenReturn(true);

        assertThatThrownBy(() -> adapter.lockForMembership(42L))
                .isInstanceOf(NotFoundException.class)
                .extracting(e -> ((NotFoundException) e).getErrorCode())
                .isEqualTo(UserErrorCode.USER_NOT_FOUND);
    }

    @Test
    @DisplayName("未收到注销事件时仅锁定生命周期，不要求注册投影已同步")
    void shouldAllowMembershipWhenDeletionNotRecorded() {
        adapter.lockForMembership(42L);
        verify(lifecycle).lockAndCheckDeleted(42L);
    }
}
