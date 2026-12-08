package com.eagle.system.message.announcement.infrastructure.cache;

import com.eagle.system.message.announcement.application.port.AnnouncementCachePort;
import com.eagle.system.message.announcement.domain.event.AnnouncementPublishedEvent;
import com.eagle.system.message.announcement.domain.event.AnnouncementRevokedEvent;
import com.eagle.system.message.announcement.domain.model.AnnouncementCategory;
import com.eagle.system.message.announcement.domain.model.TargetType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("AnnouncementCacheEvictionListener")
class AnnouncementCacheEvictionListenerTest {

    @Mock
    private AnnouncementCachePort announcementCache;

    @InjectMocks
    private AnnouncementCacheEvictionListener listener;

    @Test
    @DisplayName("发布提交后应失效有效公告缓存")
    void shouldEvictCacheOnPublished() {
        listener.onAnnouncementPublished(new AnnouncementPublishedEvent(
                1L, AnnouncementCategory.SYSTEM, TargetType.ALL, "t", "c"));

        verify(announcementCache).invalidateActiveCache();
    }

    @Test
    @DisplayName("撤回提交后应失效有效公告缓存")
    void shouldEvictCacheOnRevoked() {
        listener.onAnnouncementRevoked(new AnnouncementRevokedEvent(1L));

        verify(announcementCache).invalidateActiveCache();
    }

    @Test
    @DisplayName("缓存失效失败时应吞掉异常并打告警日志，避免影响其他事务后监听器")
    void shouldSwallowCacheEvictionFailure() {
        doThrow(new RuntimeException("redis down")).when(announcementCache).invalidateActiveCache();

        assertThatCode(() -> listener.onAnnouncementRevoked(new AnnouncementRevokedEvent(1L)))
                .doesNotThrowAnyException();
    }
}
