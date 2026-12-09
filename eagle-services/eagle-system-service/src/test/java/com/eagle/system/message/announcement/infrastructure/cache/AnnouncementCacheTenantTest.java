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
import org.redisson.api.RedissonClient;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    private void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
    }

    @Test
    @DisplayName("enabled=false 时保持原有全局 Redisson 键名")
    @SuppressWarnings("unchecked")
    void shouldUseLegacyKeysWhenMultiTenancyDisabled() {
        RBucket<String> activeBucket = mock(RBucket.class);
        RBucket<Long> cursorBucket = mock(RBucket.class);
        when(redissonClient.<String>getBucket("announcement:active:v1")).thenReturn(activeBucket);
        when(redissonClient.<Long>getBucket("announcement:cursor:v1:42")).thenReturn(cursorBucket);
        when(announcementRepository.findAllActive(any())).thenReturn(List.of());

        List<AnnouncementSnapshot> active = cache.loadActive();
        cache.setCursor(42L, LocalDateTime.of(2026, 12, 9, 10, 0));

        assertThat(active).isEmpty();
        verify(activeBucket).set(eq("[]"), any(Duration.class));
        verify(cursorBucket).set(any(Long.class), any(Duration.class));
    }

    @Test
    @DisplayName("enabled=true 时按租户前缀隔离活跃公告列表、用户游标与失效清理")
    @SuppressWarnings("unchecked")
    void shouldIsolateActiveAnnouncementsAndUserCursorsByTenant() {
        enableMultiTenancy();
        RBucket<String> bucketA = mock(RBucket.class);
        RBucket<String> bucketB = mock(RBucket.class);
        RBucket<Long> cursorA = mock(RBucket.class);
        RBucket<Long> cursorB = mock(RBucket.class);
        when(redissonClient.<String>getBucket("t:t_a:announcement:active:v1")).thenReturn(bucketA);
        when(redissonClient.<String>getBucket("t:t_b:announcement:active:v1")).thenReturn(bucketB);
        when(redissonClient.<Long>getBucket("t:t_a:announcement:cursor:v1:42")).thenReturn(cursorA);
        when(redissonClient.<Long>getBucket("t:t_b:announcement:cursor:v1:42")).thenReturn(cursorB);

        Announcement annA = Announcement.publish(
                AnnouncementCategory.SYSTEM, "租户A公告", "内容A", TargetType.ALL, null,
                LocalDateTime.now().minusMinutes(5), null);
        when(announcementRepository.findAllActive(any())).thenReturn(List.of(annA));

        List<AnnouncementSnapshot> listA = TenantContextHolder.runAsTenant("t_a", cache::loadActive);
        assertThat(listA).hasSize(1);
        assertThat(listA.getFirst().title()).isEqualTo("租户A公告");

        TenantContextHolder.runAsTenant("t_b", cache::loadActive);
        TenantContextHolder.runAsTenant("t_a", cache::invalidateActiveCache);
        TenantContextHolder.runAsTenant("t_a", () -> cache.setCursor(42L, LocalDateTime.of(2026, 12, 9, 10, 0)));
        TenantContextHolder.runAsTenant("t_b", () -> cache.setCursor(42L, LocalDateTime.of(2026, 12, 9, 11, 0)));

        verify(bucketA).set(any(String.class), any(Duration.class));
        verify(bucketB).set(any(String.class), any(Duration.class));
        verify(bucketA).delete();
        verify(cursorA).set(any(Long.class), any(Duration.class));
        verify(cursorB).set(any(Long.class), any(Duration.class));
    }
}
