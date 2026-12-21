package com.eagle.system.message.announcement.infrastructure.cache;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.message.announcement.application.dto.AnnouncementSnapshot;
import com.eagle.system.message.announcement.domain.model.Announcement;
import com.eagle.system.message.announcement.domain.model.AnnouncementCategory;
import com.eagle.system.message.announcement.domain.model.TargetType;
import com.eagle.system.message.announcement.domain.repository.AnnouncementRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RBucket;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AnnouncementCache 多租户键隔离测试")
class AnnouncementCacheTenantTest {

    @Mock
    private RedissonClient redissonClient;
    @Mock
    private AnnouncementRepository announcementRepository;

    private AnnouncementCache cache;

    @BeforeEach
    void setUp() {
        cache = new AnnouncementCache(redissonClient, announcementRepository, new ObjectMapper());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("预约前预热的空快照在生效前失效，临界时刻不回填")
    void shouldShortenCacheWhenNextPublicationIsNear() {
        var time = LocalDateTime.of(2026, 12, 21, 12, 0);
        RBucket<String> active = mock(RBucket.class);
        when(redissonClient.<String>getBucket("announcement:active:v2:0")).thenReturn(active);
        when(announcementRepository.nextPublication(any())).thenReturn(java.util.Optional.of(time.plusSeconds(9)));
        cache.loadActive(time);
        cache.loadActive(time.plusSeconds(8));
        var ttl = org.mockito.ArgumentCaptor.forClass(Duration.class);
        verify(active).set(eq("[]"), ttl.capture());
        assertThat(ttl.getValue()).isPositive().isLessThan(Duration.ofSeconds(9));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("快照 Redis 不可用时从仓储读取，回填失败仍返回查询结果")
    void shouldLoadSnapshotWhenRedisFails() {
        when(redissonClient.getBucket("announcement:active:v2:0"))
                .thenThrow(new org.redisson.client.RedisException("offline"));
        when(announcementRepository.findAllActive(any())).thenReturn(List.of());
        assertThat(cache.loadActive(LocalDateTime.of(2026, 12, 9, 10, 0))).isEmpty();
        verify(announcementRepository).findAllActive(any());
    }

    private void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
    }

    @Test
    @DisplayName("标记已读事务回滚时不能留下游标缓存")
    void shouldNotCacheCursorWhenTransactionRollsBack() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            cache.setCursor(42L, LocalDateTime.parse("2026-12-09T10:00:00.123456"));
            TransactionSynchronizationUtils.triggerAfterCompletion(
                    TransactionSynchronization.STATUS_ROLLED_BACK);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        verifyNoInteractions(redissonClient);
    }

    @Test
    @DisplayName("数据库微秒游标经缓存往返后保持精度")
    @SuppressWarnings("unchecked")
    void shouldKeepMicrosecondsWhenReadingCursor() {
        RBucket<String> bucket = mock(RBucket.class);
        when(redissonClient.<String>getBucket("announcement:cursor:v3:42", StringCodec.INSTANCE)).thenReturn(bucket);
        var time = LocalDateTime.parse("2026-12-09T10:00:00.123456");
        when(bucket.get()).thenReturn(null, "2026-12-09T10:00:00.123456000");
        assertThat(cache.getCursor(42L)).isNull();
        assertThat(cache.getCursor(42L)).isEqualTo(time);
    }

    @Test
    @DisplayName("游标提交后才写入，租户以注册回调时的上下文为准")
    void shouldAdvanceOriginalTenantCursorOnlyWhenCommitted() {
        enableMultiTenancy();
        RScript script = mock(RScript.class);
        when(redissonClient.getScript(StringCodec.INSTANCE)).thenReturn(script);
        TransactionSynchronizationManager.initSynchronization();
        try {
            TenantContextHolder.runAsTenant("alpha", () ->
                    cache.setCursor(42L, LocalDateTime.parse("2026-12-09T10:00:00.123456")));
            verifyNoInteractions(script);
            TenantContextHolder.runAsTenant("beta", TransactionSynchronizationUtils::triggerAfterCommit);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        verifyAdvance(script, "t:alpha:announcement:cursor:v3:42", "2026-12-09T10:00:00.123456000");
    }

    private static void verifyAdvance(RScript script, String key, String time) {
        verify(script).eval(RScript.Mode.READ_WRITE, AnnouncementCache.ADVANCE_CURSOR,
                RScript.ReturnType.LONG, List.of(key), time, "10");
    }

    @Test
    @DisplayName("多租户关闭时公告和新版游标均不添加租户前缀")
    @SuppressWarnings("unchecked")
    void shouldUseGlobalKeysWhenMultiTenancyDisabled() {
        RBucket<String> activeBucket = mock(RBucket.class);
        RScript script = mock(RScript.class);
        when(redissonClient.getScript(StringCodec.INSTANCE)).thenReturn(script);
        when(redissonClient.<String>getBucket("announcement:active:v2:0")).thenReturn(activeBucket);
        when(announcementRepository.findAllActive(any())).thenReturn(List.of());

        List<AnnouncementSnapshot> active = cache.loadActive(LocalDateTime.of(2026, 12, 9, 10, 0));
        cache.setCursor(42L, LocalDateTime.of(2026, 12, 9, 10, 0));

        assertThat(active).isEmpty();
        verify(activeBucket).set(eq("[]"), any(Duration.class));
        verifyAdvance(script, "announcement:cursor:v3:42", "2026-12-09T10:00:00.000000000");
    }

    @Test
    @DisplayName("enabled=true 时按租户前缀隔离活跃公告列表、用户游标与失效清理")
    @SuppressWarnings("unchecked")
    void shouldIsolateActiveAnnouncementsAndUserCursorsByTenant() {
        enableMultiTenancy();
        RBucket<String> bucketA = mock(RBucket.class);
        RBucket<String> bucketB = mock(RBucket.class);
        RScript script = mock(RScript.class);
        when(redissonClient.getScript(StringCodec.INSTANCE)).thenReturn(script);
        when(redissonClient.<String>getBucket("t:t_a:announcement:active:v2:0")).thenReturn(bucketA);
        when(redissonClient.<String>getBucket("t:t_b:announcement:active:v2:0")).thenReturn(bucketB);

        Announcement annA = Announcement.publish(
                AnnouncementCategory.SYSTEM, "租户A公告", "内容A", TargetType.ALL, null,
                LocalDateTime.now().minusMinutes(5), null);
        when(announcementRepository.findAllActive(any())).thenReturn(List.of(annA));

        var asOf = LocalDateTime.of(2026, 12, 9, 12, 0);
        List<AnnouncementSnapshot> listA = TenantContextHolder.runAsTenant("t_a", () -> cache.loadActive(asOf));
        assertThat(listA).hasSize(1);
        assertThat(listA.getFirst().title()).isEqualTo("租户A公告");

        TenantContextHolder.runAsTenant("t_b", () -> cache.loadActive(asOf));
        TenantContextHolder.runAsTenant("t_a", cache::invalidateActiveCache);
        TenantContextHolder.runAsTenant("t_a", () -> cache.setCursor(42L, LocalDateTime.of(2026, 12, 9, 10, 0)));
        TenantContextHolder.runAsTenant("t_b", () -> cache.setCursor(42L, LocalDateTime.of(2026, 12, 9, 11, 0)));

        verify(announcementRepository, org.mockito.Mockito.times(2)).findAllActive(asOf);
        verify(bucketA).set(any(String.class), any(Duration.class));
        verify(bucketB).set(any(String.class), any(Duration.class));
        verify(bucketA).delete();
        verifyAdvance(script, "t:t_a:announcement:cursor:v3:42", "2026-12-09T10:00:00.000000000");
        verifyAdvance(script, "t:t_b:announcement:cursor:v3:42", "2026-12-09T11:00:00.000000000");
    }

    @Test
    @DisplayName("公告失效失败后最多两个并发回源，释放后正常读取")
    void shouldLimitLoadsWhenInvalidationFails() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(2);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(redissonClient.getBucket("announcement:active:v2:0"))
                .thenThrow(new org.redisson.client.RedisException("offline"));
        org.assertj.core.api.Assertions.assertThatThrownBy(cache::invalidateActiveCache)
                .isInstanceOf(org.redisson.client.RedisException.class);
        when(announcementRepository.findAllActive(any())).thenAnswer(call -> {
            entered.countDown();
            release.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return List.of();
        });
        var asOf = LocalDateTime.now();
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> cache.loadActive(asOf));
            var two = pool.submit(() -> cache.loadActive(asOf));
            try {
                assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> cache.loadActive(asOf))
                        .isInstanceOf(com.eagle.common.exception.ServiceException.class);
            } finally {
                release.countDown();
            }
            assertThat(one.get()).isEmpty();
            assertThat(two.get()).isEmpty();
            assertThat(cache.loadActive(asOf)).isEmpty();
        }
    }
}
