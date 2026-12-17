package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.userrole.domain.repository.UserRepository;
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
    private final UserRepository users = mock(UserRepository.class);
    private final TenantAccountLifecycleAdapter adapter = new TenantAccountLifecycleAdapter(lifecycle, users);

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
    @DisplayName("未知或非法账号不能创建成员，注册同步完成后可重试")
    void shouldRequireUserWhenRegistrationPending() {
        assertThatThrownBy(() -> adapter.lockForMembership(0)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> adapter.lockForMembership(42L)).isInstanceOf(NotFoundException.class);
        when(users.existsByAccountId(42L)).thenReturn(true);
        adapter.lockForMembership(42L);
        verify(lifecycle, org.mockito.Mockito.times(2)).lockAndCheckDeleted(42L);
    }
}
