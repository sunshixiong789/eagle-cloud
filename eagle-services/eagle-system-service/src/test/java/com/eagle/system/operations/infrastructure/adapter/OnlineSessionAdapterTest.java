package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import com.eagle.system.operations.infrastructure.remote.AuthOnlineUserClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("OnlineSessionAdapter")
class OnlineSessionAdapterTest {

    @Mock
    private AuthOnlineUserClient client;

    @InjectMocks
    private OnlineSessionAdapter adapter;

    @Test
    @DisplayName("认证服务未确认强退时必须向运维调用方透传失败")
    void shouldPropagateFailureWhenRevocationIsNotConfirmed() {
        var failure = new org.springframework.web.client.ResourceAccessException("timeout");
        doThrow(failure).when(client).forceLogout("jti");
        assertThatThrownBy(() -> adapter.forceLogout("jti")).isSameAs(failure);
    }

    @Test
    @DisplayName("listOnlineUsers 与 forceLogout 应委托 AuthOnlineUserClient")
    void shouldDelegateToAuthOnlineUserClient() {
        var snapshot = new OnlineUserSnapshot(
                "jti-1", 10L, "alice", "127.0.0.1",
                LocalDateTime.now(), LocalDateTime.now(), "Chrome", "macOS", 3600L);
        when(client.listOnlineUsers()).thenReturn(List.of(snapshot));

        assertThat(adapter.listOnlineUsers()).containsExactly(snapshot);

        adapter.forceLogout("jti-1");
        verify(client).forceLogout("jti-1");
    }
}
