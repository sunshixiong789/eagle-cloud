package com.eagle.system.userrole.infrastructure.remote;

import com.eagle.common.exception.ServiceException;
import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserRoleAuthClientFacade")
class UserRoleAuthClientFacadeTest {

    @Mock
    private AuthUserOnlineClient onlineUserClient;

    @Mock
    private AuthAccountBlacklistClient blacklistClient;

    @Mock
    private AuthAccountClient accountClient;

    @InjectMocks
    private UserRoleAuthClientFacade facade;

    @Test
    @DisplayName("租户在线批查每个分片均携带同一租户，不访问全局接口")
    void shouldKeepTenantWhenPartitioningOnlineQueries() {
        var ids = new LinkedHashSet<Long>();
        for (long id = 1; id <= 105; id++) {
            ids.add(id);
        }
        when(onlineUserClient.findTenantOnlineAccountIds(eq("alpha"), any()))
                .thenReturn(Set.of(1L), Set.of(105L));
        assertThat(facade.findOnlineAccountIds("alpha", ids)).containsExactly(1L, 105L);
        verify(onlineUserClient, times(2)).findTenantOnlineAccountIds(eq("alpha"), any());
        verify(onlineUserClient, times(0)).findOnlineAccountIds(any());
    }

    @Test
    @DisplayName("租户批查不可用时保留错误，不向全局查询或将成员标为离线")
    void shouldRejectFallbackWhenTenantOnlineQueryFails() {
        var cause = new ResourceAccessException("unavailable");
        Set<Long> ids = Set.of(1L);
        when(onlineUserClient.findTenantOnlineAccountIds(eq("alpha"), any())).thenThrow(cause);
        assertThatThrownBy(() -> facade.findOnlineAccountIds("alpha", ids)).isSameAs(cause);
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(
                facade, "findOnlineAccountIdsFallback", "alpha", ids, cause))
                .isInstanceOf(ServiceException.class).hasCause(cause);
        Set<Long> legacy = ReflectionTestUtils.invokeMethod(facade, "findOnlineAccountIdsFallback", null, ids, cause);
        assertThat(legacy).isEmpty();
        verify(onlineUserClient, times(0)).findOnlineAccountIds(any());
    }

    @Test
    @DisplayName("滚动升级期间旧版 Auth 返回 404 时应转换为 503 依赖不可用而非透传 404")
    void shouldTranslateNotFoundToServiceUnavailableDuringRollingUpgrade() {
        var notFound = com.eagle.common.exception.codes.CommonErrorCode.NOT_FOUND.toNotFoundException();
        when(onlineUserClient.findTenantOnlineAccountIds(eq("alpha"), any())).thenThrow(notFound);
        assertThatThrownBy(() -> facade.findOnlineAccountIds("alpha", Set.of(1L)))
                .isInstanceOf(ServiceException.class)
                .hasCause(notFound);
    }

    @Test
    @DisplayName("空集合输入直接返回空结果，不发起远程调用")
    void shouldReturnEmptyForEmptyInputs() {
        assertThat(facade.findAccounts(Set.of())).isEmpty();
        assertThat(facade.findBlacklistsByAccountIds(Set.of())).isEmpty();
        assertThat(facade.findOnlineAccountIds(null, Set.of())).isEmpty();
        verifyNoInteractions(onlineUserClient, blacklistClient, accountClient);
    }

    @Test
    @DisplayName("超过 100 个账号 ID 时按分片调用批量接口")
    void shouldChunkBatchCallsOverOneHundredIds() {
        Set<Long> ids = new LinkedHashSet<>();
        for (long i = 1; i <= 105; i++) {
            ids.add(i);
        }
        when(accountClient.findBatch(any())).thenReturn(List.of(new AccountSnapshot(1L, "u1", null)));
        when(blacklistClient.findBatchByAccountIds(any())).thenReturn(List.of(new AccountBlacklistSnapshot(9L, "1")));
        when(onlineUserClient.findOnlineAccountIds(any())).thenReturn(Set.of(1L));

        assertThat(facade.findAccounts(ids)).hasSize(2);
        assertThat(facade.findBlacklistsByAccountIds(ids)).hasSize(2);
        assertThat(facade.findOnlineAccountIds(null, ids)).containsExactly(1L);
        verify(accountClient, times(2)).findBatch(any());
        verify(blacklistClient, times(2)).findBatchByAccountIds(any());
        verify(onlineUserClient, times(2)).findOnlineAccountIds(any());
    }

    @Test
    @DisplayName("单账号与全量计数委托对应内部客户端")
    void shouldDelegateSingleQueries() {
        when(onlineUserClient.listJtisByAccount(7L)).thenReturn(List.of("jti-7"));
        when(blacklistClient.findByAccountId(7L)).thenReturn(ResponseEntity.noContent().build());
        when(accountClient.count()).thenReturn(88L);

        assertThat(facade.listJtisByAccount(7L)).containsExactly("jti-7");
        assertThat(facade.findBlacklistByAccountId(7L).getStatusCode().value()).isEqualTo(204);
        assertThat(facade.countAccounts()).isEqualTo(88L);
    }
}
