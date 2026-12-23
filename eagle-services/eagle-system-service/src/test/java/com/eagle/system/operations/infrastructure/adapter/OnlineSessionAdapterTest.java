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
    private org.mockito.MockedStatic<com.eagle.resource.server.util.SecurityUtils> identity;

    @org.junit.jupiter.api.BeforeEach
    void attachActor() {
        identity = org.mockito.Mockito.mockStatic(com.eagle.resource.server.util.SecurityUtils.class);
        identity.when(com.eagle.resource.server.util.SecurityUtils::getCurrentUserId).thenReturn(72L);
        org.slf4j.MDC.put(com.eagle.common.dto.ErrorResult.MDC_REQUEST_ID, "operator-test");
    }

    @org.junit.jupiter.api.AfterEach
    void releaseActor() {
        identity.close();
        org.slf4j.MDC.remove(com.eagle.common.dto.ErrorResult.MDC_REQUEST_ID);
    }


    @Mock
    private AuthOnlineUserClient client;

    @InjectMocks
    private OnlineSessionAdapter adapter;

    @Test
    @DisplayName("认证服务未确认强退时必须向运维调用方透传失败")
    void shouldPropagateFailureWhenRevocationIsNotConfirmed() {
        var failure = new org.springframework.web.client.ResourceAccessException("timeout");
        doThrow(failure).when(client).forceLogout("jti", 72L, "operator-test");
        assertThatThrownBy(() -> adapter.forceLogout("jti")).isSameAs(failure);
    }

    @Test
    @DisplayName("统计或分页中断时不能降级为空结果")
    void shouldFailWhenReadIsInterrupted() {
        var failure = new org.springframework.web.client.ResourceAccessException("timeout");
        when(client.count("t1")).thenThrow(failure);
        when(client.page("t1", 0, 2)).thenThrow(failure);
        assertThatThrownBy(() -> adapter.count("t1")).isInstanceOf(com.eagle.common.exception.ServiceException.class);
        assertThatThrownBy(() -> adapter.page("t1", 0, 2)).isInstanceOf(com.eagle.common.exception.ServiceException.class);
    }

    @Test
    @DisplayName("listOnlineUsers 与 forceLogout 应委托 AuthOnlineUserClient")
    void shouldDelegateToAuthOnlineUserClient() {
        var snapshot = new OnlineUserSnapshot(
                "jti-1", 10L, "alice", "127.0.0.1",
                LocalDateTime.now(), LocalDateTime.now(), "Chrome", "macOS", 3600L);
        when(client.page("t1", 2, 1)).thenReturn(
                new com.eagle.system.operations.domain.port.OnlineSessionPort.Page(3, List.of(snapshot)));

        assertThat(adapter.page("t1", 2, 1).users()).containsExactly(snapshot);

        adapter.forceLogout("jti-1");
        verify(client).forceLogout("jti-1", 72L, "operator-test");
    }

    @Test
    @DisplayName("MDC 中包含非法字符的请求标识时拒绝透传强退调用")
    void shouldRejectMalformedRequestIdBeforeCallingAuth() {
        org.slf4j.MDC.put(com.eagle.common.dto.ErrorResult.MDC_REQUEST_ID, "bad/req id");
        assertThatThrownBy(() -> adapter.forceLogout("jti-1"))
                .isInstanceOf(IllegalStateException.class);
    }
}
