package com.eagle.system.message.announcement.domain.model;

import com.eagle.common.exception.DomainException;
import com.eagle.system.message.announcement.domain.event.AnnouncementRevokedEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.DomainEvents;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DisplayName("Announcement 聚合根")
class AnnouncementTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 5, 21, 12, 0);

    @Test
    @DisplayName("已过期和恰到期的即时公告都必须拒绝")
    void shouldRejectExpiredWhenPublishing() {
        for (var end : List.of(NOW, NOW.minusSeconds(1))) {
            assertThrows(DomainException.class, () -> Announcement.publish(AnnouncementCategory.SYSTEM,
                    "t", "c", TargetType.ALL, null, NOW.minusHours(1), end, NOW));
        }
    }

    @Nested
    @DisplayName("publish")
    class Publish {

        @Test
        @DisplayName("ALL 类型：targetFilterJson 置 null（不需要受众数据）")
        void allTypeClearsFilter() {
            Announcement a = Announcement.publish(
                    AnnouncementCategory.SYSTEM, "t", "c",
                    TargetType.ALL, TargetFilter.ofRoles(List.of("admin")),
                    NOW, null);
            assertThat(a.getTargetFilterJson()).isNull();
        }

        @Test
        @DisplayName("ROLE 类型：保留 targetFilterJson")
        void roleTypeKeepsFilter() {
            Announcement a = Announcement.publish(
                    AnnouncementCategory.MAINTENANCE, "t", "c",
                    TargetType.ROLE, TargetFilter.ofRoles(List.of("admin")),
                    NOW, null);
            assertThat(a.getTargetFilterJson()).contains("admin");
        }

        @Test
        @DisplayName("expireTime 早于 publishTime → DomainException")
        void rejectsInvalidExpire() {
            assertThrows(DomainException.class, () -> Announcement.publish(
                    AnnouncementCategory.SYSTEM, "t", "c",
                    TargetType.ALL, null,
                    NOW, NOW.minusHours(1)));
        }
    }

    @Nested
    @DisplayName("isActiveAt")
    class IsActiveAt {

        @Test
        @DisplayName("已发布、未过期、未撤回 → true")
        void positive() {
            Announcement a = publishAll(NOW.minusHours(1), NOW.plusHours(1));
            assertThat(a.isActiveAt(NOW)).isTrue();
        }

        @Test
        @DisplayName("publishTime 在未来 → false")
        void notYetPublished() {
            Announcement a = publishAll(NOW.plusHours(1), null);
            assertThat(a.isActiveAt(NOW)).isFalse();
        }

        @Test
        @DisplayName("过期 → false")
        void expired() {
            Announcement a = publishAll(NOW.minusHours(2), NOW.minusHours(1));
            assertThat(a.isActiveAt(NOW)).isFalse();
        }

        @Test
        @DisplayName("撤回 → false")
        void revoked() {
            Announcement a = publishAll(NOW.minusHours(1), null);
            a.revoke();
            assertThat(a.isActiveAt(NOW)).isFalse();
        }

        @Test
        @DisplayName("expireTime 为 null → 永久有效")
        void neverExpires() {
            Announcement a = publishAll(NOW.minusYears(5), null);
            assertThat(a.isActiveAt(NOW)).isTrue();
        }
    }

    @Nested
    @DisplayName("isVisibleTo")
    class IsVisibleTo {

        @Test
        @DisplayName("ALL：所有用户可见")
        void allVisible() {
            Announcement a = publishAll(NOW, null);
            assertThat(a.isVisibleTo(Set.of(), Set.of())).isTrue();
            assertThat(a.isVisibleTo(Set.of("user"), Set.of("any"))).isTrue();
        }

        @Test
        @DisplayName("ROLE：用户角色命中即可见")
        void roleVisibleByMatch() {
            Announcement a = Announcement.publish(
                    AnnouncementCategory.SYSTEM, "t", "c",
                    TargetType.ROLE, TargetFilter.ofRoles(List.of("admin")),
                    NOW, null);
            assertThat(a.isVisibleTo(Set.of("admin"), Set.of())).isTrue();
            assertThat(a.isVisibleTo(Set.of("user"), Set.of())).isFalse();
        }

        @Test
        @DisplayName("TAG：用户标签命中即可见")
        void tagVisibleByMatch() {
            Announcement a = Announcement.publish(
                    AnnouncementCategory.ACTIVITY, "t", "c",
                    TargetType.TAG, TargetFilter.ofTags(List.of("vip")),
                    NOW, null);
            assertThat(a.isVisibleTo(Set.of(), Set.of("vip"))).isTrue();
            assertThat(a.isVisibleTo(Set.of("vip"), Set.of())).isFalse();
        }
    }

    @Test
    @DisplayName("revoke 幂等：首次撤回注册 AnnouncementRevokedEvent，重复调用不再重复注册")
    void revokeIsIdempotent() throws Exception {
        Announcement a = publishAll(NOW, null);
        ReflectionTestUtils.setField(a, "id", 10L);
        a.revoke();
        a.revoke();
        assertThat(a.isRevoked()).isTrue();
        Method domainEvents = findDomainEventsMethod(a.getClass());
        Collection<?> events = (Collection<?>) domainEvents.invoke(a);
        assertThat(events).hasSize(1);
        assertThat(events.iterator().next()).isInstanceOfSatisfying(AnnouncementRevokedEvent.class,
                event -> assertThat(event.getAnnouncementId()).isEqualTo(10L));
    }

    @Test
    @DisplayName("预约入库仅发刷新事件，到点复核后只产生一次发布事件，撤回和过期不发正文")
    void shouldPublishOnceWhenScheduleBecomesActive() throws Exception {
        for (String state : List.of("active", "revoked", "expired")) {
            var item = Announcement.publish(AnnouncementCategory.SYSTEM, "t", "c", TargetType.ALL, null,
                    NOW, NOW.plusSeconds(2), NOW.minusSeconds(5));
            ReflectionTestUtils.setField(item, "id", 12L);
            ReflectionTestUtils.invokeMethod(item, "onPostPersist");
            Collection<?> events = (Collection<?>) findDomainEventsMethod(item.getClass()).invoke(item);
            assertThat(events).extracting(e -> e.getClass().getSimpleName()).containsExactly("AnnouncementScheduledEvent");
            assertThat(item.activateIfDue(NOW.minusNanos(1))).isFalse();
            if ("revoked".equals(state)) {
                item.revoke();
            }
            assertThat(item.activateIfDue("expired".equals(state) ? NOW.plusSeconds(2) : NOW))
                    .isEqualTo(!"revoked".equals(state));
            assertThat(item.activateIfDue(NOW.plusSeconds(1))).isFalse();
            assertThat(events.stream().filter(e -> e instanceof
                    com.eagle.system.message.announcement.domain.event.AnnouncementPublishedEvent).count())
                    .isEqualTo("active".equals(state) ? 1 : 0);
        }
    }

    private static Method findDomainEventsMethod(Class<?> type) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.isAnnotationPresent(DomainEvents.class)) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        throw new IllegalStateException("@DomainEvents method not found on " + type.getName());
    }

    private Announcement publishAll(LocalDateTime publishTime, LocalDateTime expireTime) {
        return Announcement.publish(AnnouncementCategory.SYSTEM, "t", "c",
                TargetType.ALL, null, publishTime, expireTime, publishTime.minusSeconds(1));
    }
}
