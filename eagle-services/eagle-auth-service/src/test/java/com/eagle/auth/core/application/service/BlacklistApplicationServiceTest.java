package com.eagle.auth.core.application.service;

import com.eagle.auth.core.application.support.BlacklistCacheReconciler;

import com.eagle.common.exception.ConflictException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.auth.core.application.command.AddBlacklistCommand;
import com.eagle.auth.core.application.command.BlacklistQuery;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Blacklist;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.auth.core.domain.repository.BlacklistRepository;
import com.eagle.auth.core.domain.port.BlacklistCacheStore;
import com.eagle.auth.core.domain.port.BlacklistCacheStore.Membership;
import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.auth.core.config.AdminProperties;
import com.eagle.common.exception.AppException;
import com.eagle.common.exception.DomainException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.BeforeEach;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BlacklistApplicationServiceTest {

    @Mock
    BlacklistRepository repository;
    @Mock
    BlacklistCacheStore cacheStore;
    @Mock
    AccountRepository accountRepository;
    @Mock
    AdminProperties adminProperties;
    BlacklistApplicationService service;

    @BeforeEach
    void setUp() {
        service = new BlacklistApplicationService(repository,
                new BlacklistCacheReconciler(cacheStore, new SimpleMeterRegistry(), Runnable::run),
                accountRepository, adminProperties);
    }

    @Test
    @DisplayName("缓存阻塞时仅保留四个任务，权威判定无需等待，缓存异常后归还名额")
    void shouldBoundRepairsWhenCacheStalls() throws Exception {
        var registry = new SimpleMeterRegistry();
        var repairs = new BlacklistCacheReconciler(cacheStore, registry);
        service = new BlacklistApplicationService(repository, repairs, accountRepository, adminProperties);
        var entered = new java.util.concurrent.CountDownLatch(4);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(cacheStore.membership(any(), any())).thenAnswer(i -> {
            entered.countDown();
            release.await(5, java.util.concurrent.TimeUnit.SECONDS);
            throw new IllegalStateException();
        });
        try {
            for (int i = 0; i < 8; i++) {
                assertThat(service.isBlacklisted(BlacklistType.IP, "192.0.2." + i)).isFalse();
            }
            assertThat(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(registry.get("eagle.blacklist.repair.active").gauge().value()).isEqualTo(4);
            assertThat(registry.get("eagle.blacklist.repair.skipped").counter().count()).isEqualTo(4);
        } finally {
            release.countDown();
        }
        org.mockito.Mockito.verify(cacheStore, org.mockito.Mockito.timeout(3000).times(4)).membership(any(), any());
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
        while (registry.get("eagle.blacklist.repair.active").gauge().value() > 0 && System.nanoTime() < until) {
            Thread.sleep(5);
        }
        assertThat(registry.get("eagle.blacklist.repair.failures").counter().count()).isEqualTo(4);
    }

    @Nested
    @DisplayName("addToBlacklist")
    class Add {
        @Test
        @DisplayName("应保存")
        void shouldSave() {
            when(repository.findByTypeAndValue(BlacklistType.PHONE, "13800138000"))
                    .thenReturn(Optional.empty());
            when(repository.save(any(Blacklist.class)))
                    .thenAnswer(i -> i.getArgument(0));

            service.addToBlacklist(new AddBlacklistCommand(
                    BlacklistType.PHONE, "13800138000", "test", null, 99L, "admin"));

            verify(repository).save(any(Blacklist.class));
        }

        @Test
        @DisplayName("应拒绝重复")
        void shouldRejectDuplicate() {
            when(repository.findByTypeAndValue(BlacklistType.PHONE, "13800138000"))
                    .thenReturn(Optional.of(Blacklist.create(
                            BlacklistType.PHONE, "13800138000", null, null, null, null)));

            assertThrows(ConflictException.class,
                    () -> service.addToBlacklist(new AddBlacklistCommand(
                            BlacklistType.PHONE, "13800138000", null, null, 99L, "admin")));
            verify(repository, never()).save(any());
        }

        @Test
        @DisplayName("既有记录已过期时允许替换重新加黑")
        void shouldReplaceExpiredEntryWhenReadding() {
            Blacklist expired = org.mockito.Mockito.spy(Blacklist.create(
                    BlacklistType.PHONE, "13800138000", null,
                    LocalDateTime.now().plusDays(1), 99L, "admin"));
            org.mockito.Mockito.doReturn(true).when(expired).isExpired(any());
            when(repository.findByTypeAndValue(BlacklistType.PHONE, "13800138000"))
                    .thenReturn(Optional.of(expired));
            when(repository.save(any(Blacklist.class))).thenAnswer(i -> i.getArgument(0));

            service.addToBlacklist(new AddBlacklistCommand(
                    BlacklistType.PHONE, "13800138000", "reban", null, 99L, "admin"));

            verify(repository).delete(expired);
            verify(repository).flush();
            verify(repository).save(any(Blacklist.class));
        }

        @Test
        @DisplayName("账号已不存在时仍拒绝重复规则，不读取缓存或误判管理员")
        void shouldRejectDuplicateWhenAccountHasBeenRemoved() {
            var type = BlacklistType.ACCOUNT_ID;
            when(accountRepository.findById(903L)).thenReturn(Optional.empty());
            when(repository.findByTypeAndValue(type, "903"))
                    .thenReturn(Optional.of(Blacklist.create(type, "903", null, null, null, null)));
            var failure = assertThrows(ConflictException.class, () -> service.addToBlacklist(
                    new AddBlacklistCommand(type, "903", null, null, 99L, "operator")));
            assertEquals(AuthErrorCode.BLACKLIST_DUPLICATE, failure.getErrorCode());
            verify(repository, never()).save(any());
            org.mockito.Mockito.verifyNoInteractions(cacheStore);
        }

        @Test
        @DisplayName("应拒绝管理员账号ID")
        void shouldRejectAdminAccountId() {
            Account admin = Account.create("admin", "{bcrypt}encoded", "13800138000", null);
            when(adminProperties.getUsername()).thenReturn("admin");
            when(accountRepository.findById(100L)).thenReturn(Optional.of(admin));

            AppException ex = assertThrows(DomainException.class,
                    () -> service.addToBlacklist(new AddBlacklistCommand(
                            BlacklistType.ACCOUNT_ID, "100",
                            null, null, 99L, "operator")));

            assertEquals(AuthErrorCode.ADMIN_ACCOUNT_PROTECTED, ex.getErrorCode());
            verify(repository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("removeFromBlacklist")
    class Remove {
        @Test
        @DisplayName("不Found")
        void notFound() {
            when(repository.findById(99L)).thenReturn(Optional.empty());
            assertThrows(NotFoundException.class, () -> service.removeFromBlacklist(99L));
        }
    }

    @Nested
    @DisplayName("isBlacklisted")
    class IsBlack {

        @Test
        @DisplayName("规则已提交但缓存漏写时由数据库拒绝并修复缓存")
        void shouldEnforceCommittedRuleWhenCacheMissedWrite() {
            var rule = Blacklist.create(BlacklistType.IP, "1.1.1.1", null, null, null, null);
            when(cacheStore.membership(rule.getType(), rule.getValue())).thenReturn(Membership.ABSENT);
            when(repository.findByTypeAndValue(rule.getType(), rule.getValue())).thenReturn(Optional.of(rule));
            assertThat(service.isBlacklisted(rule.getType(), rule.getValue())).isTrue();
            verify(cacheStore).add(rule.getType(), rule.getValue());
        }

        @Test
        @DisplayName("缓存未命中")
        void cacheMiss() {
            when(cacheStore.membership(BlacklistType.IP, "1.1.1.1")).thenReturn(Membership.ABSENT);
            assertFalse(service.isBlacklisted(BlacklistType.IP, "1.1.1.1"));
            verify(repository).findByTypeAndValue(BlacklistType.IP, "1.1.1.1");
            verify(cacheStore, never()).remove(any(), any());
        }

        @Test
        @DisplayName("缓存读取失败时依照数据库结果判断且不追加故障写入")
        void shouldUseDatabaseWhenCacheIsUnknown() {
            var type = BlacklistType.EMAIL;
            String value = "probe@example.invalid";
            when(cacheStore.membership(type, value)).thenReturn(Membership.UNKNOWN);
            when(repository.findByTypeAndValue(type, value))
                    .thenReturn(Optional.of(Blacklist.create(type, value, null, null, null, null)))
                    .thenReturn(Optional.empty());
            assertThat(service.isBlacklisted(type, value)).isTrue();
            assertThat(service.isBlacklisted(type, value)).isFalse();
            verify(cacheStore, never()).add(any(), any());
            verify(cacheStore, never()).remove(any(), any());
        }

        @Test
        @DisplayName("数据库失败时明确不可用且不以缓存作决定，恢复后可再次核对")
        void shouldRejectWhenAuthoritativeLookupFails() {
            when(repository.findByTypeAndValue(BlacklistType.IP, "1.1.1.1"))
                    .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("offline"))
                    .thenReturn(Optional.empty());
            assertThatThrownBy(() -> service.isBlacklisted(BlacklistType.IP, "1.1.1.1"))
                    .isInstanceOfSatisfying(com.eagle.common.exception.ServiceException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.SERVICE_UNAVAILABLE));
            org.mockito.Mockito.verifyNoInteractions(cacheStore);
            assertThat(service.isBlacklisted(BlacklistType.IP, "1.1.1.1")).isFalse();
        }

        @Test
        @DisplayName("四个并发查询占满名单预算时立即拒绝，完成后释放名额")
        void shouldBoundLookupsWhenDatabaseIsBusy() throws Exception {
            var entered = new java.util.concurrent.CountDownLatch(4);
            var release = new java.util.concurrent.CountDownLatch(1);
            when(repository.findByTypeAndValue(any(), any())).thenAnswer(invocation -> {
                entered.countDown();
                assertThat(release.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                return Optional.empty();
            });
            when(cacheStore.membership(any(), any())).thenReturn(Membership.ABSENT);
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var running = java.util.stream.IntStream.range(0, 4)
                        .mapToObj(i -> pool.submit(() -> service.isBlacklisted(BlacklistType.IP, "192.0.2." + i)))
                        .toList();
                try {
                    assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                    assertThatThrownBy(() -> service.isBlacklisted(BlacklistType.IP, "192.0.2.5"))
                            .isInstanceOfSatisfying(com.eagle.common.exception.ServiceException.class,
                                    ex -> assertThat(ex.getErrorCode()).isEqualTo(CommonErrorCode.SERVICE_UNAVAILABLE));
                    verify(repository, org.mockito.Mockito.times(4)).findByTypeAndValue(any(), any());
                } finally {
                    release.countDown();
                }
                for (var result : running) {
                    assertThat(result.get()).isFalse();
                }
            }
            assertThat(service.isBlacklisted(BlacklistType.IP, "192.0.2.6")).isFalse();
        }

        @Test
        @DisplayName("命中")
        void hit() {
            when(cacheStore.membership(BlacklistType.IP, "1.1.1.1")).thenReturn(Membership.PRESENT);
            when(repository.findByTypeAndValue(BlacklistType.IP, "1.1.1.1"))
                    .thenReturn(Optional.of(Blacklist.create(
                            BlacklistType.IP, "1.1.1.1", null, null, null, null)));
            assertTrue(service.isBlacklisted(BlacklistType.IP, "1.1.1.1"));
        }

        @Test
        @DisplayName("Db缺失时应清理缓存")
        void shouldEvictCacheWhenDbMissing() {
            when(cacheStore.membership(BlacklistType.IP, "1.1.1.1")).thenReturn(Membership.PRESENT);
            when(repository.findByTypeAndValue(BlacklistType.IP, "1.1.1.1"))
                    .thenReturn(Optional.empty());

            assertFalse(service.isBlacklisted(BlacklistType.IP, "1.1.1.1"));

            verify(cacheStore).remove(BlacklistType.IP, "1.1.1.1");
            // 关键：不再走 removeFromBlacklist（同类调用会失效事务），
            // 也就不应触发 repository.delete / publishRemovedEvent。
            verify(repository, never()).delete(any());
            verify(repository, never()).deleteById(any());
        }

        @Test
        @DisplayName("Expired时应清理缓存")
        void shouldEvictCacheWhenExpired() {
            Blacklist expired = Blacklist.create(
                    BlacklistType.IP, "1.1.1.1", null,
                    LocalDateTime.now().plusDays(1), 99L, "admin");
            // 直接构造一个已过期的实例（构造时强制 expiresAt 未来，再用反射不可行，
            // 改为 mock isExpired 行为）
            Blacklist expiredSpy = org.mockito.Mockito.spy(expired);
            org.mockito.Mockito.doReturn(true).when(expiredSpy).isExpired(any());

            when(cacheStore.membership(BlacklistType.IP, "1.1.1.1")).thenReturn(Membership.PRESENT);
            when(repository.findByTypeAndValue(BlacklistType.IP, "1.1.1.1"))
                    .thenReturn(Optional.of(expiredSpy));

            assertFalse(service.isBlacklisted(BlacklistType.IP, "1.1.1.1"));

            verify(cacheStore).remove(BlacklistType.IP, "1.1.1.1");
            verify(repository, never()).delete(any());
        }
    }

    @Nested
    @DisplayName("purgeExpired")
    class Purge {
        @Test
        @DisplayName("lyExpired时应Purge")
        void shouldPurgeOnlyExpired() {
            Blacklist active = Blacklist.create(
                    BlacklistType.IP, "1.1.1.1", null, null, 1L, "admin");
            Blacklist expired = org.mockito.Mockito.spy(Blacklist.create(
                    BlacklistType.IP, "2.2.2.2", null,
                    LocalDateTime.now().plusDays(1), 1L, "admin"));
            org.mockito.Mockito.doReturn(true).when(expired).isExpired(any());

            org.springframework.data.domain.Page<Blacklist> page =
                    new org.springframework.data.domain.PageImpl<>(List.of(active, expired));
            when(repository.findAll(any(org.springframework.data.domain.Pageable.class)))
                    .thenReturn(page);

            int n = service.purgeExpired();
            assertEquals(1, n);
            verify(repository).delete(expired);
            verify(repository, never()).delete(active);
        }
    }

    @Test
    @DisplayName("查询黑名单仅在指定类型且检索值有效时按值筛选")
    void shouldKeepTypeFilterWhenSearchValueIsBlank() {
        var page = Pageable.ofSize(10);
        var type = BlacklistType.IP;
        var result = Page.<Blacklist>empty(page);
        when(repository.findAll(page)).thenReturn(result);
        when(repository.findByType(type, page)).thenReturn(result);
        when(repository.findByTypeAndValueContaining(type, "192.0.2", page)).thenReturn(result);

        assertEquals(result, service.queryBlacklist(new BlacklistQuery(null, null), page));
        assertEquals(result, service.queryBlacklist(new BlacklistQuery(type, null), page));
        assertEquals(result, service.queryBlacklist(new BlacklistQuery(type, " "), page));
        assertEquals(result, service.queryBlacklist(new BlacklistQuery(type, "192.0.2"), page));
        verify(repository).findAll(page);
        verify(repository, org.mockito.Mockito.times(2)).findByType(type, page);
        verify(repository).findByTypeAndValueContaining(type, "192.0.2", page);
    }

    @Test
    @DisplayName("过期黑名单拒绝入库，普通账号可设置未来截止时间，定时清理不能提前移除")
    void shouldKeepValidEntryWhenPurgingBeforeDeadline() {
        var now = LocalDateTime.now();
        var error = assertThrows(DomainException.class, () -> service.addToBlacklist(
                new AddBlacklistCommand(BlacklistType.IP, "192.0.2.1", null, now.minusMinutes(1), 99L, "operator")));
        assertEquals(AuthErrorCode.ACCOUNT_FREEZE_UNTIL_INVALID, error.getErrorCode());
        verify(repository, never()).save(any());

        when(accountRepository.findById(101L)).thenReturn(Optional.of(Account.create("user", "encoded", null, null)));
        when(adminProperties.getUsername()).thenReturn("admin");
        when(repository.save(any(Blacklist.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var saved = service.addToBlacklist(
                new AddBlacklistCommand(BlacklistType.ACCOUNT_ID, "101", null, now.plusDays(1), 99L, "operator"));
        when(repository.findAll(Pageable.unpaged())).thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(saved)));
        assertEquals(0, service.purgeExpired());
        verify(repository, never()).delete(any());
    }
}
