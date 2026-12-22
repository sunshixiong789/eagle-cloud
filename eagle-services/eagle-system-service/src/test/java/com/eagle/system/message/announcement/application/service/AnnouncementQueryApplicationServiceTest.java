package com.eagle.system.message.announcement.application.service;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.system.message.domain.port.MessageWriteGuard;
import com.eagle.system.message.announcement.domain.model.AnnouncementCategory;
import com.eagle.system.message.announcement.domain.model.TargetFilter;
import com.eagle.system.message.announcement.domain.model.TargetType;
import com.eagle.system.message.announcement.domain.model.UserAnnouncementCursor;
import com.eagle.system.message.announcement.domain.repository.UserAnnouncementCursorRepository;
import com.eagle.system.message.announcement.application.dto.AnnouncementSnapshot;
import com.eagle.system.message.announcement.application.dto.UserAnnouncementItem;
import com.eagle.system.message.announcement.application.port.AnnouncementCachePort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AnnouncementQueryApplicationService")
class AnnouncementQueryApplicationServiceTest {

    private static final Long USER_ID = 100L;
    private static final LocalDateTime T1 = LocalDateTime.of(2026, 5, 1, 10, 0);
    private static final LocalDateTime T2 = LocalDateTime.of(2026, 5, 10, 10, 0);
    private static final LocalDateTime T3 = LocalDateTime.of(2026, 5, 20, 10, 0);

    @Mock
    private AnnouncementCachePort announcementCache;

    @Mock
    private UserAnnouncementCursorRepository cursorRepository;

    @Mock
    private MessageWriteGuard writes;

    private AnnouncementQueryApplicationService service;

    @BeforeEach
    void setClock() {
        service = serviceAt(T3);
    }

    private AnnouncementQueryApplicationService serviceAt(LocalDateTime time) {
        return new AnnouncementQueryApplicationService(announcementCache, cursorRepository, writes,
                Clock.fixed(time.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
    }

    @Nested
    @DisplayName("listForUser")
    class ListForUser {

        @BeforeEach
        void setupActiveAnnouncements() {
            // 三条公告：ALL/ROLE(admin)/TAG(vip)，时间各异
            AnnouncementSnapshot all = new AnnouncementSnapshot(1L, AnnouncementCategory.SYSTEM,
                    "全员", "x", TargetType.ALL, null, T1, null);
            AnnouncementSnapshot adminOnly = new AnnouncementSnapshot(2L, AnnouncementCategory.MAINTENANCE,
                    "管理员", "x", TargetType.ROLE,
                    TargetFilter.ofRoles(List.of("admin")).toJson(), T2, null);
            AnnouncementSnapshot vipOnly = new AnnouncementSnapshot(3L, AnnouncementCategory.ACTIVITY,
                    "VIP", "x", TargetType.TAG,
                    TargetFilter.ofTags(List.of("vip")).toJson(), T3, null);
            when(announcementCache.loadActive(T3)).thenReturn(List.of(all, adminOnly, vipOnly));
        }

        @Test
        @DisplayName("普通用户：只见 ALL")
        void plainUserSeesAllOnly() {
            when(announcementCache.getCursor(USER_ID)).thenReturn(LocalDateTime.MIN);

            List<UserAnnouncementItem> result = service.listForUser(USER_ID, Set.of("user"), Set.of());

            assertThat(result).extracting(item -> item.snapshot().id()).containsExactly(1L);
        }

        @Test
        @DisplayName("admin 角色：见 ALL + admin 公告，按 publish_time 降序")
        void adminSeesAllAndAdminOnly() {
            when(announcementCache.getCursor(USER_ID)).thenReturn(LocalDateTime.MIN);

            List<UserAnnouncementItem> result = service.listForUser(USER_ID, Set.of("admin"), Set.of());

            assertThat(result).extracting(item -> item.snapshot().id()).containsExactly(2L, 1L);
        }

        @Test
        @DisplayName("vip 标签：见 ALL + vip 公告")
        void vipSeesAllAndVipOnly() {
            when(announcementCache.getCursor(USER_ID)).thenReturn(LocalDateTime.MIN);

            List<UserAnnouncementItem> result = service.listForUser(USER_ID, Set.of(), Set.of("vip"));

            assertThat(result).extracting(item -> item.snapshot().id()).containsExactly(3L, 1L);
        }

        @Test
        @DisplayName("已确认的公告在列表中标记已读")
        void readMarksByCursor() {
            when(announcementCache.getCursor(USER_ID)).thenReturn(T2);
            receipts(T2, Set.of(1L, 2L));

            List<UserAnnouncementItem> result = service.listForUser(USER_ID, Set.of("admin"), Set.of());

            // T2 公告 read=true，T1 公告 read=true（都不晚于 cursor），T3 不可见
            assertThat(result).extracting(item -> item.snapshot().id(), UserAnnouncementItem::read)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple(2L, true),
                            org.assertj.core.groups.Tuple.tuple(1L, true)
                    );
        }
    }

    @Nested
    @DisplayName("countUnread")
    class CountUnread {

        @Test
        @DisplayName("仅可见且未读的计入")
        void onlyVisibleAndUnread() {
            AnnouncementSnapshot all = new AnnouncementSnapshot(1L, AnnouncementCategory.SYSTEM,
                    "x", "x", TargetType.ALL, null, T1, null);
            AnnouncementSnapshot adminOnly = new AnnouncementSnapshot(2L, AnnouncementCategory.SYSTEM,
                    "x", "x", TargetType.ROLE,
                    TargetFilter.ofRoles(List.of("admin")).toJson(), T2, null);
            when(announcementCache.loadActive(T3)).thenReturn(List.of(all, adminOnly));
            when(announcementCache.getCursor(USER_ID)).thenReturn(T1);
            receipts(T1, Set.of(1L));

            long unread = service.countUnread(USER_ID, Set.of("admin"), Set.of());

            assertThat(unread).isEqualTo(1L); // 只有 T2 admin 公告未读
        }
    }

    @Nested
    @DisplayName("markAllRead")
    class MarkAllRead {

        @Test
        @DisplayName("游标推进到最大可见 publish_time，新建 cursor")
        void createsCursorIfMissing() {
            AnnouncementSnapshot all = new AnnouncementSnapshot(1L, AnnouncementCategory.SYSTEM,
                    "x", "x", TargetType.ALL, null, T2, null);
            when(announcementCache.loadActive(T3)).thenReturn(List.of(all));
            when(cursorRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());
            when(cursorRepository.save(any())).thenAnswer(i -> i.getArgument(0));

            service.markAllRead(USER_ID, Set.of(), Set.of());

            verify(cursorRepository).save(any(UserAnnouncementCursor.class));
            verify(announcementCache).setCursor(USER_ID, T2);
        }

        @Test
        @DisplayName("无可见公告时不推进游标，避免漏显的预约公告被误读")
        void shouldKeepCursorWhenNoItemsVisible() {
            when(announcementCache.loadActive(T3)).thenReturn(List.of());

            service.markAllRead(USER_ID, Set.of(), Set.of());

            org.mockito.Mockito.verifyNoInteractions(cursorRepository);
            verify(announcementCache, org.mockito.Mockito.never()).setCursor(any(), any());
        }
    }

    @Test
    @DisplayName("缓存跨越过期瞬间时，全员、角色和标签公告在列表、未读数与已读游标中同时失效")
    void shouldExcludeExpiredRecipientsWhenWarmSnapshotCrossesDeadline() {
        var roles = Set.of("admin");
        var tags = Set.of("vip");
        var active = List.of(
                new AnnouncementSnapshot(1L, AnnouncementCategory.SYSTEM, "保留", "x", TargetType.ALL, null, T1, null),
                new AnnouncementSnapshot(2L, AnnouncementCategory.SYSTEM, "全员", "x", TargetType.ALL, null, T2, T3),
                new AnnouncementSnapshot(3L, AnnouncementCategory.SYSTEM, "角色", "x", TargetType.ROLE,
                        TargetFilter.ofRoles(List.of("admin")).toJson(), T2.plusHours(1), T3),
                new AnnouncementSnapshot(4L, AnnouncementCategory.SYSTEM, "标签", "x", TargetType.TAG,
                        TargetFilter.ofTags(List.of("vip")).toJson(), T2.plusHours(2), T3),
                new AnnouncementSnapshot(5L, AnnouncementCategory.SYSTEM, "待发布", "x", TargetType.ALL,
                        null, T3.plusSeconds(1), null));
        when(announcementCache.getCursor(USER_ID)).thenReturn(T1);
        receipts(T1, Set.of(1L));
        var before = T3.minusNanos(1000);
        when(announcementCache.loadActive(before)).thenReturn(active);
        var early = serviceAt(before);
        assertThat(early.countUnread(USER_ID, roles, tags)).isEqualTo(3);
        assertThat(early.listForUser(USER_ID, roles, tags)).extracting(UserAnnouncementItem::read)
                .containsExactly(false, false, false, true);
        assertThat(early.countUnread(USER_ID, null, null)).isOne();
        early.markAllRead(USER_ID, roles, tags);
        verify(announcementCache).setCursor(USER_ID, T2.plusHours(2));

        for (var time : List.of(T3, T3.plusNanos(1000))) {
            when(announcementCache.loadActive(time)).thenReturn(active);
            var current = serviceAt(time);
            assertThat(current.countUnread(USER_ID, roles, tags)).isZero();
            assertThat(current.listForUser(USER_ID, roles, tags)).extracting(item -> item.snapshot().id()).containsExactly(1L);
            current.markAllRead(USER_ID, roles, tags);
        }
        verify(announcementCache, org.mockito.Mockito.times(3)).setCursor(USER_ID, T2.plusHours(2));
    }

    @Test
    @DisplayName("预热预约快照后生效前不可见且不推进游标，生效时未读，到期即隐藏")
    void shouldRespectBothBoundariesWhenScheduledItemIsCached() {
        var snapshot = new AnnouncementSnapshot(8L, AnnouncementCategory.SYSTEM, "预约", "正文",
                TargetType.ALL, null, T2, T2.plusSeconds(3));
        when(announcementCache.loadActive(any())).thenReturn(List.of(snapshot));
        when(announcementCache.getCursor(USER_ID)).thenReturn(T1);
        var early = serviceAt(T2.minusNanos(1000));
        assertThat(early.listForUser(USER_ID, Set.of(), Set.of())).isEmpty();
        early.markAllRead(USER_ID, Set.of(), Set.of());
        org.mockito.Mockito.verifyNoInteractions(cursorRepository);
        for (var time : List.of(T2, T2.plusSeconds(1))) {
            var current = serviceAt(time);
            assertThat(current.countUnread(USER_ID, Set.of(), Set.of())).isOne();
            assertThat(current.listForUser(USER_ID, Set.of(), Set.of())).containsExactly(new UserAnnouncementItem(snapshot, false));
        }
        assertThat(serviceAt(T2.plusSeconds(3)).countUnread(USER_ID, Set.of(), Set.of())).isZero();
    }

    @Test
    @DisplayName("无缓存时读取已保存的游标，较旧的存量公告不能让游标倒退")
    void shouldPreserveStoredCursorWhenOnlyOlderItemsRemain() {
        var cursor = UserAnnouncementCursor.initial(USER_ID, T2);
        cursor.acknowledge(Set.of(1L), Set.of());
        when(cursorRepository.findByUserId(USER_ID)).thenReturn(Optional.of(cursor));
        when(announcementCache.loadActive(T3)).thenReturn(List.of(
                new AnnouncementSnapshot(1L, AnnouncementCategory.SYSTEM, "保留", "x", TargetType.ALL, null, T1, null)));
        assertThat(service.countUnread(USER_ID, Set.of(), Set.of())).isZero();
        service.markAllRead(USER_ID, Set.of(), Set.of());
        verify(cursorRepository).save(cursor);
        assertThat(cursor.getLastReadPublishTime()).isEqualTo(T2);
    }

    @Test
    @DisplayName("旧快照仅追加回执，受众资格恢复不重置已读，只清理权威失效记录")
    void shouldMergeReceiptsWhenOlderSnapshotFinishesLast() {
        var cursor = UserAnnouncementCursor.initial(USER_ID, T2);
        cursor.acknowledge(Set.of(2L, 3L, 4L), Set.of());
        when(cursorRepository.findByUserId(USER_ID)).thenReturn(Optional.of(cursor));
        var first = new AnnouncementSnapshot(1L, AnnouncementCategory.SYSTEM, "早", "x",
                TargetType.ALL, null, T1, null);
        var role = new AnnouncementSnapshot(3L, AnnouncementCategory.SYSTEM, "角色", "x",
                TargetType.ROLE, TargetFilter.ofRoles(List.of("admin")).toJson(), T1, null);
        when(announcementCache.loadActive(T3)).thenReturn(List.of(first), List.of(first, role));
        when(cursorRepository.retiredIds(Set.of(1L, 2L, 3L, 4L), T3)).thenReturn(Set.of(4L));
        TenantContextHolder.runAsTenant("blue", () -> service.markAllRead(USER_ID, Set.of(), Set.of()));
        var order = org.mockito.Mockito.inOrder(cursorRepository);
        order.verify(cursorRepository).lockReceipts("blue", USER_ID);
        order.verify(cursorRepository).findByUserId(USER_ID);
        assertThat(cursor.receipts()).containsExactlyInAnyOrder(1L, 2L, 3L);
        assertThat(cursor.getLastReadPublishTime()).isEqualTo(T2);
        TenantContextHolder.runAsTenant("blue", () ->
                assertThat(service.countUnread(USER_ID, Set.of("admin"), Set.of())).isZero());
    }

    private void receipts(LocalDateTime time, Set<Long> ids) {
        var cursor = UserAnnouncementCursor.initial(USER_ID, time);
        cursor.acknowledge(ids, Set.of());
        when(cursorRepository.findByUserId(USER_ID)).thenReturn(Optional.of(cursor));
    }

    @Test
    @DisplayName("同一时间补录、较早补录和新增受众均不能继承旧读位")
    void shouldKeepNewlyVisibleItemsUnreadWhenCursorIsAhead() {
        receipts(T2, Set.of(8L));
        when(announcementCache.getCursor(USER_ID)).thenReturn(T2);
        when(announcementCache.loadActive(T3)).thenReturn(List.of(
                new AnnouncementSnapshot(8L, AnnouncementCategory.SYSTEM, "旧", "x", TargetType.ALL, null, T2, null),
                new AnnouncementSnapshot(7L, AnnouncementCategory.SYSTEM, "同", "x", TargetType.ALL, null, T2, null),
                new AnnouncementSnapshot(6L, AnnouncementCategory.SYSTEM, "补", "x", TargetType.ALL, null, T1, null),
                new AnnouncementSnapshot(5L, AnnouncementCategory.SYSTEM, "角色", "x", TargetType.ROLE,
                        TargetFilter.ofRoles(List.of("admin")).toJson(), T1, null)));
        assertThat(service.countUnread(USER_ID, Set.of(), Set.of())).isEqualTo(2);
        service.markAllRead(USER_ID, Set.of(), Set.of());
        assertThat(service.countUnread(USER_ID, Set.of("admin"), Set.of())).isOne();
    }
}
