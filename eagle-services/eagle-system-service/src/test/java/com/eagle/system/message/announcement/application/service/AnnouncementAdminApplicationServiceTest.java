package com.eagle.system.message.announcement.application.service;

import com.eagle.system.message.announcement.application.command.PublishAnnouncementCommand;
import com.eagle.system.message.announcement.domain.model.Announcement;
import com.eagle.system.message.announcement.domain.model.AnnouncementCategory;
import com.eagle.system.message.announcement.domain.model.TargetType;
import com.eagle.system.message.announcement.domain.model.TargetFilter;

import java.util.List;
import com.eagle.system.message.announcement.domain.repository.AnnouncementRepository;
import com.eagle.system.message.domain.port.MessageWriteGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnnouncementAdminApplicationServiceTest {
    private final AnnouncementRepository repository = mock(AnnouncementRepository.class);
    private final MessageWriteGuard writes = mock(MessageWriteGuard.class);
    private final AnnouncementAdminApplicationService service = new AnnouncementAdminApplicationService(repository, writes);

    @Test
    @DisplayName("拒绝空角色、混入空白的角色和标签预约，历史记录不受影响")
    void shouldRejectUnusableAudienceWhenPublishing() {
        for (var filter : java.util.Arrays.asList(null, TargetFilter.empty(), TargetFilter.ofTags(List.of("vip")),
                TargetFilter.ofRoles(List.of("admin", " ")), TargetFilter.ofRoles(List.of(" admin")))) {
            for (var type : List.of(TargetType.TAG, TargetType.ROLE)) {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.publish(new PublishAnnouncementCommand(
                        AnnouncementCategory.SYSTEM, "t", "c", type, filter, LocalDateTime.of(2100, 1, 1, 0, 0), null)))
                        .isInstanceOf(com.eagle.common.exception.DomainException.class);
            }
        }
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("预约持久化不触发即时发布，撤回与发布复核使用同一把锁")
    void shouldCancelPendingPublicationWhenRevoked() {
        when(writes.lockAndCheck()).thenReturn(MessageWriteGuard.State.WRITABLE);
        when(repository.save(any(Announcement.class))).thenAnswer(call -> call.getArgument(0));
        var future = service.publish(new PublishAnnouncementCommand(AnnouncementCategory.SYSTEM, "t", "c",
                TargetType.ALL, null, LocalDateTime.of(2100, 1, 1, 0, 0), null));
        assertThat(future.isPublicationPending()).isTrue();
        when(repository.lockForPublication(1L)).thenReturn(Optional.of(future));
        service.revoke(1L);
        service.activate(1L);
        verify(repository, times(2)).lockForPublication(1L);
        verify(repository, times(2)).save(future);
        assertThat(future.isPublicationPending()).isFalse();
        assertThat(service.publish(new PublishAnnouncementCommand(AnnouncementCategory.SYSTEM, "t", "c",
                TargetType.ALL, null, null, null)).isPublicationPending()).isFalse();
    }

    @Test
    @DisplayName("两个副本依次锁到同一条到点预约时仅第一次保存事件")
    void shouldSaveOnceWhenBothReplicasActivate() {
        when(writes.lockAndCheck()).thenReturn(MessageWriteGuard.State.WRITABLE);
        var due = LocalDateTime.of(2020, 1, 1, 0, 0);
        var item = Announcement.publish(AnnouncementCategory.SYSTEM, "t", "c", TargetType.ALL, null,
                due, null, due.minusSeconds(10));
        when(repository.lockForPublication(2L)).thenReturn(Optional.of(item));
        service.activate(2L);
        service.activate(2L);
        verify(writes, times(2)).lockAndCheck();
        verify(repository).save(item);
    }

    @Test
    @DisplayName("租户永久关闭时终止预约不再重扫，暂冻结时未过期公告静默跳过、已过期直接收口")
    void shouldHandleClosedAndPausedTenantsWithoutRollbackStorm() {
        var due = LocalDateTime.of(2020, 1, 1, 0, 0);
        var closedItem = Announcement.publish(AnnouncementCategory.SYSTEM, "t", "c", TargetType.ALL, null,
                due, null, due.minusSeconds(10));
        when(writes.lockAndCheck()).thenReturn(MessageWriteGuard.State.CLOSED);
        when(repository.lockForPublication(3L)).thenReturn(Optional.of(closedItem));
        service.activate(3L);
        assertThat(closedItem.isPublicationPending()).isFalse();
        verify(repository).save(closedItem);

        // 已经收口（非 pending）的公告在 CLOSED / PAUSED 下不再重复写库。
        service.activate(3L);
        verify(repository, times(1)).save(closedItem);

        var pausedActive = Announcement.publish(AnnouncementCategory.SYSTEM, "t", "c", TargetType.ALL, null,
                due, LocalDateTime.of(2100, 1, 1, 0, 0), due.minusSeconds(10));
        var pausedExpired = Announcement.publish(AnnouncementCategory.SYSTEM, "t", "c", TargetType.ALL, null,
                due, due.plusMinutes(5), due.minusSeconds(10));
        when(writes.lockAndCheck()).thenReturn(MessageWriteGuard.State.PAUSED);
        when(repository.lockForPublication(4L)).thenReturn(Optional.of(pausedActive));
        when(repository.lockForPublication(5L)).thenReturn(Optional.of(pausedExpired));
        service.activate(4L);
        service.activate(5L);
        service.activate(5L);
        assertThat(pausedActive.isPublicationPending()).isTrue();
        assertThat(pausedExpired.isPublicationPending()).isFalse();
        verify(repository, times(0)).save(pausedActive);
        verify(repository, times(1)).save(pausedExpired);
    }
}
