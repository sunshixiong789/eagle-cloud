package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import com.eagle.system.userrole.infrastructure.remote.AuthAccountClient;
import com.eagle.system.userrole.infrastructure.remote.UserRoleAuthClientFacade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AccountQueryAdapter")
class AccountQueryAdapterTest {

    @Mock
    private AuthAccountClient accountClient;

    @Mock
    private UserRoleAuthClientFacade facade;

    @InjectMocks
    private AccountQueryAdapter adapter;

    @Test
    @DisplayName("应委托客户端及门面并过滤非法黑名单账号标识")
    void shouldDelegateAndMapBlacklistsSafely() {
        var snapshot = new AccountSnapshot(100L, "alice", "13800138000");
        when(accountClient.findByUsername("alice")).thenReturn(snapshot);
        when(facade.findAccounts(Set.of(100L))).thenReturn(List.of(snapshot));
        when(facade.countAccounts()).thenReturn(10L);
        when(facade.listJtisByAccount(100L)).thenReturn(List.of("jti-1"));
        when(facade.findOnlineAccountIds(null, Set.of(100L))).thenReturn(Set.of(100L));
        when(facade.findBlacklistByAccountId(100L)).thenReturn(ResponseEntity.noContent().build());
        when(facade.findBlacklistsByAccountIds(Set.of(100L))).thenReturn(List.of(
                new AccountBlacklistSnapshot(1L, "100"),
                new AccountBlacklistSnapshot(2L, "invalid-id")));

        assertThat(adapter.findByUsername("alice")).isEqualTo(snapshot);
        assertThat(adapter.findAccounts(Set.of(100L))).containsExactly(snapshot);
        assertThat(adapter.countAccounts()).isEqualTo(10L);
        assertThat(adapter.isOnline(100L)).isTrue();
        assertThat(adapter.findOnlineAccountIds(null, Set.of(100L))).containsExactly(100L);
        assertThat(adapter.findBlacklist(100L)).isEmpty();
        assertThat(adapter.findBlacklists(Set.of(100L)))
                .containsOnlyKeys(100L);
    }
}
