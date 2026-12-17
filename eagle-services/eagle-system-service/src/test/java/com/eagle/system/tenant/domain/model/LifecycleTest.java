package com.eagle.system.tenant.domain.model;

import com.eagle.common.exception.AppException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LifecycleTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2027, 1, 1, 0, 0);

    @Test
    @DisplayName("到期瞬间拒绝业务，续期只允许向后延长")
    void shouldRequireExtensionWhenExpired() {
        var tenant = Tenant.create("a", "A", null, null, null, NOW, null, null);
        assertThat(tenant.lifecycle(NOW)).isEqualTo("EXPIRED");
        assertThatThrownBy(() -> tenant.renew(NOW, NOW)).isInstanceOf(AppException.class);
        tenant.renew(NOW.plusDays(3), NOW);
        assertThat(tenant.lifecycle(NOW)).isEqualTo("ACTIVE");
        assertThatThrownBy(() -> tenant.renew(NOW.plusDays(2), NOW)).isInstanceOf(AppException.class);
        tenant.suspend();
        assertThat(tenant.lifecycle(NOW)).isEqualTo("SUSPENDED");
        assertThatThrownBy(() -> tenant.requestClosure(NOW)).isInstanceOf(AppException.class);
        tenant.activate();
        tenant.requestClosure(NOW);
        assertThatThrownBy(() -> tenant.cancelClosure(NOW.plusDays(3))).isInstanceOf(AppException.class);
    }

    @Test
    @DisplayName("注销冻结不可绕过，截止后只能关闭且保持旧删除终态")
    void shouldRefuseRecoveryWhenGracePeriodEnds() {
        var tenant = Tenant.create("b", "B", null, null, null, null, null, null);
        assertThatThrownBy(() -> tenant.renew(NOW.plusDays(1), NOW)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tenant.completeClosure(NOW)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tenant.cancelClosure(NOW)).isInstanceOf(AppException.class);
        tenant.suspend();
        assertThatThrownBy(() -> tenant.cancelClosure(NOW)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tenant.completeClosure(NOW)).isInstanceOf(AppException.class);
        tenant.activate();
        tenant.requestClosure(NOW);
        assertThatThrownBy(tenant::activate).isInstanceOf(AppException.class);
        assertThatThrownBy(tenant::markDeleted).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tenant.completeClosure(NOW)).isInstanceOf(AppException.class);
        tenant.cancelClosure(NOW.plusDays(1));
        tenant.requestClosure(NOW);
        var deadline = NOW.plusDays(7);
        assertThatThrownBy(() -> tenant.cancelClosure(deadline)).isInstanceOf(AppException.class);
        tenant.completeClosure(deadline);
        assertThat(tenant.lifecycle(deadline)).isEqualTo("CLOSED");
        assertThatThrownBy(tenant::activate).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tenant.cancelClosure(deadline)).isInstanceOf(AppException.class);
    }

    @Test
    @DisplayName("邀请在到期瞬间失效，已接受后不能再撤销或重复接受")
    void shouldRejectReuseWhenExpiredOrAccepted() {
        var invitation = new TenantInvitation("a", "hash", 1L, NOW);
        assertThatThrownBy(() -> invitation.accept(1L, NOW)).isInstanceOf(AppException.class);
        invitation.accept(2L, NOW.minusSeconds(1));
        assertThatThrownBy(invitation::revoke).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> invitation.accept(1L, NOW.minusSeconds(1))).isInstanceOf(AppException.class);
    }
}
