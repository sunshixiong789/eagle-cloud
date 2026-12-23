package com.eagle.auth.core.infrastructure.event;

import com.eagle.auth.core.domain.event.BlacklistAddedEvent;
import com.eagle.auth.core.domain.event.BlacklistRemovedEvent;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.Blacklist;
import com.eagle.auth.core.domain.repository.BlacklistRepository;
import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.auth.core.domain.port.BlacklistCacheStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BlacklistCacheSyncHandlerTest {

    @Mock
    BlacklistRepository rules;
    @Mock
    BlacklistCacheStore cacheStore;
    @Mock
    OnlineUserPort onlineUserPort;
    @Mock
    AccountRepository accountRepository;
    @InjectMocks
    BlacklistCacheSyncHandler handler;

    @Nested
    @DisplayName("onAdded")
    class OnAdded {

        @Test
        @DisplayName("onAdded 不应绑定只读事务，避免后续 forceLogout 删除授权记录触发 PostgreSQL 25006")
        void shouldNotBindReadOnlyTransactionOnAdded() throws Exception {
            var method = BlacklistCacheSyncHandler.class.getMethod("onAdded", BlacklistAddedEvent.class);
            var tx = method.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
            org.assertj.core.api.Assertions.assertThat(tx).isNull();
        }

        @Test
        @DisplayName("账号 ID 加入黑名单时应强制登出所有会话")
        void shouldForceLogoutAllSessionsForAccountId() {
            BlacklistAddedEvent event = new BlacklistAddedEvent(1L, BlacklistType.ACCOUNT_ID, "42", null);
            when(onlineUserPort.listJtisByAccount(42L)).thenReturn(List.of("jti-a", "jti-b"));

            currentRule(event);
            handler.onAdded(event);

            verify(cacheStore).add(BlacklistType.ACCOUNT_ID, "42");
            verify(onlineUserPort).forceLogout("jti-a");
            verify(onlineUserPort).forceLogout("jti-b");
        }

        @Test
        @DisplayName("手机号加入黑名单时应解析账号并强制登出")
        void shouldResolveAccountByPhoneAndForceLogout() {
            BlacklistAddedEvent event = new BlacklistAddedEvent(1L, BlacklistType.PHONE, "13800138000", null);
            Account account = mockAccount(99L);
            when(accountRepository.findByPhone("13800138000")).thenReturn(Optional.of(account));
            when(onlineUserPort.listJtisByAccount(99L)).thenReturn(List.of("jti-x"));

            currentRule(event);
            handler.onAdded(event);

            verify(cacheStore).add(BlacklistType.PHONE, "13800138000");
            verify(onlineUserPort).forceLogout("jti-x");
        }

        @Test
        @DisplayName("openid 未找到账号时应回退使用 unionid")
        void shouldFallbackToUnionidWhenOpenidNotFound() {
            BlacklistAddedEvent event = new BlacklistAddedEvent(1L, BlacklistType.OPENID, "ox", null);
            Account account = mockAccount(7L);
            when(accountRepository.findByWechatBindingOpenid("ox")).thenReturn(Optional.empty());
            when(accountRepository.findByWechatBindingUnionid("ox")).thenReturn(Optional.of(account));
            when(onlineUserPort.listJtisByAccount(7L)).thenReturn(List.of("jti-y"));

            currentRule(event);
            handler.onAdded(event);

            verify(onlineUserPort).forceLogout("jti-y");
        }

        @Test
        @DisplayName("IP 类型黑名单应跳过登出")
        void shouldSkipLogoutWhenIpType() {
            BlacklistAddedEvent event = new BlacklistAddedEvent(1L, BlacklistType.IP, "1.1.1.1", null);

            currentRule(event);
            handler.onAdded(event);

            verify(cacheStore).add(BlacklistType.IP, "1.1.1.1");
            verify(onlineUserPort, never()).forceLogout(any());
            verifyNoInteractions(accountRepository);
        }

        @Test
        @DisplayName("邮箱类型黑名单应跳过登出")
        void shouldSkipLogoutWhenEmailType() {
            BlacklistAddedEvent event = new BlacklistAddedEvent(1L, BlacklistType.EMAIL, "x@y.com", null);

            currentRule(event);
            handler.onAdded(event);

            verify(cacheStore).add(BlacklistType.EMAIL, "x@y.com");
            verify(onlineUserPort, never()).forceLogout(any());
            verifyNoInteractions(accountRepository);
        }

        @Test
        @DisplayName("账号 ID 值非数字时应跳过登出")
        void shouldSkipLogoutWhenAccountIdValueNotNumeric() {
            BlacklistAddedEvent event = new BlacklistAddedEvent(1L, BlacklistType.ACCOUNT_ID, "not-a-number", null);

            currentRule(event);
            handler.onAdded(event);

            verify(cacheStore).add(BlacklistType.ACCOUNT_ID, "not-a-number");
            verify(onlineUserPort, never()).forceLogout(any());
        }

        @Test
        @DisplayName("手机号未映射账号时应跳过登出")
        void shouldSkipLogoutWhenPhoneNotMappedToAccount() {
            BlacklistAddedEvent event = new BlacklistAddedEvent(1L, BlacklistType.PHONE, "13900139000", null);
            when(accountRepository.findByPhone("13900139000")).thenReturn(Optional.empty());

            currentRule(event);
            handler.onAdded(event);

            verify(onlineUserPort, never()).forceLogout(any());
        }

        @Test
        @DisplayName("账号没有活跃会话时应跳过登出")
        void shouldSkipLogoutWhenAccountHasNoActiveSessions() {
            BlacklistAddedEvent event = new BlacklistAddedEvent(1L, BlacklistType.ACCOUNT_ID, "42", null);
            when(onlineUserPort.listJtisByAccount(42L)).thenReturn(List.of());

            currentRule(event);
            handler.onAdded(event);

            verify(onlineUserPort).listJtisByAccount(42L);
            verify(onlineUserPort, never()).forceLogout(any());
        }
    }

    @Nested
    @DisplayName("onRemoved")
    class OnRemoved {

        @Test
        @DisplayName("应仅清理缓存")
        void shouldEvictCacheOnly() {
            BlacklistRemovedEvent event = new BlacklistRemovedEvent(1L, BlacklistType.ACCOUNT_ID, "42");

            handler.onRemoved(event);

            verify(cacheStore).remove(BlacklistType.ACCOUNT_ID, "42");
            verifyNoInteractions(onlineUserPort);
            verifyNoInteractions(accountRepository);
        }
    }

    @Test
    @DisplayName("迟到的删除和历史新增事件不移除重建的规则或误踢新会话")
    void shouldKeepNewRuleWhenOldEventsArriveLate() {
        currentRule(new BlacklistAddedEvent(2L, BlacklistType.ACCOUNT_ID, "42", null));
        handler.onRemoved(new BlacklistRemovedEvent(1L, BlacklistType.ACCOUNT_ID, "42"));
        handler.onAdded(new BlacklistAddedEvent(1L, BlacklistType.ACCOUNT_ID, "42", null));
        verify(cacheStore, org.mockito.Mockito.times(2)).add(BlacklistType.ACCOUNT_ID, "42");
        verify(cacheStore, never()).remove(any(), any());
        verifyNoInteractions(onlineUserPort);
    }

    @Test
    @DisplayName("规则已移除时迟到的新增事件不再写入缓存或强制下线")
    void shouldIgnoreAddWhenRuleAlreadyRemoved() {
        handler.onAdded(new BlacklistAddedEvent(1L, BlacklistType.ACCOUNT_ID, "42", null));
        verify(cacheStore).remove(BlacklistType.ACCOUNT_ID, "42");
        verify(cacheStore, never()).add(any(), any());
        verifyNoInteractions(onlineUserPort);
    }

    private void currentRule(BlacklistAddedEvent event) {
        var active = org.mockito.Mockito.mock(Blacklist.class);
        when(active.getId()).thenReturn(event.id());
        when(rules.findByTypeAndValue(event.type(), event.value())).thenReturn(Optional.of(active));
    }

    private Account mockAccount(Long id) {
        Account account = org.mockito.Mockito.mock(Account.class);
        when(account.getId()).thenReturn(id);
        return account;
    }
}
