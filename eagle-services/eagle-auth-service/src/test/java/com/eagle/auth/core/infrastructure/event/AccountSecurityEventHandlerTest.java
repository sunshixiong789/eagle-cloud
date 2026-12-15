package com.eagle.auth.core.infrastructure.event;

import com.eagle.auth.core.domain.event.AccountDeletedEvent;
import com.eagle.auth.core.domain.event.AccountFrozenEvent;
import com.eagle.auth.core.domain.model.enums.FreezeReason;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountSecurityEventHandlerTest {

    @Mock
    OnlineUserPort onlineUserPort;
    @InjectMocks
    AccountSecurityEventHandler handler;

    @Test
    @DisplayName("冻结账号时应强制登出所有 JTI")
    void shouldForceLogoutAllJtis() {
        when(onlineUserPort.listJtisByAccount(100L))
                .thenReturn(List.of("jti-1", "jti-2", "jti-3"));

        handler.onAccountFrozen(new AccountFrozenEvent(
                100L, "alice", FreezeReason.ADMIN, null, 99L));

        verify(onlineUserPort).forceLogout("jti-1");
        verify(onlineUserPort).forceLogout("jti-2");
        verify(onlineUserPort).forceLogout("jti-3");
        verify(onlineUserPort, times(3)).forceLogout(anyString());
    }

    @Test
    @DisplayName("单个会话撤销失败时仍处理后续会话并上报失败")
    void shouldContinueRevocationWhenOneSessionFails() {
        var failure = new IllegalStateException("redis");
        when(onlineUserPort.listJtisByAccount(200L)).thenReturn(List.of("first", "second"));
        doThrow(failure).when(onlineUserPort).forceLogout("first");
        assertThatThrownBy(() -> handler.onAccountDeleted(new AccountDeletedEvent(200L))).isSameAs(failure);
        verify(onlineUserPort).forceLogout("second");
    }

    @Test
    @DisplayName("删除账号时应强制登出所有 JTI")
    void shouldForceLogoutAllJtisOnDeleted() {
        when(onlineUserPort.listJtisByAccount(200L))
                .thenReturn(List.of("jti-a", "jti-b"));

        handler.onAccountDeleted(new AccountDeletedEvent(200L));

        verify(onlineUserPort).forceLogout("jti-a");
        verify(onlineUserPort).forceLogout("jti-b");
        verify(onlineUserPort, times(2)).forceLogout(anyString());
    }

    @Test
    @DisplayName("安全事件处理器仅操作 Redis，不应开启多余的数据库事务")
    void shouldNotDeclareDatabaseTransactions() throws NoSuchMethodException {
        Method onFrozen = AccountSecurityEventHandler.class.getMethod("onAccountFrozen", AccountFrozenEvent.class);
        Method onDeleted = AccountSecurityEventHandler.class.getMethod("onAccountDeleted", AccountDeletedEvent.class);

        assertThat(onFrozen.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(onDeleted.isAnnotationPresent(Transactional.class)).isFalse();
    }
}
