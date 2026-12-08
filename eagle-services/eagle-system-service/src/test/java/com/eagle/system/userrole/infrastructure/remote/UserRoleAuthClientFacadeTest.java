package com.eagle.system.userrole.infrastructure.remote;

import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
    @DisplayName("空集合输入直接返回空结果，不发起远程调用")
    void shouldReturnEmptyForEmptyInputs() {
        assertThat(facade.findAccounts(Set.of())).isEmpty();
        assertThat(facade.findBlacklistsByAccountIds(Set.of())).isEmpty();
        assertThat(facade.findOnlineAccountIds(Set.of())).isEmpty();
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
        assertThat(facade.findOnlineAccountIds(ids)).containsExactly(1L);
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
