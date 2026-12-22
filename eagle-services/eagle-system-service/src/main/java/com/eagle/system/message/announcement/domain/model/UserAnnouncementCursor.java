package com.eagle.system.message.announcement.domain.model;

import com.eagle.datajpa.base.TenantAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 用户公告读位游标。
 *
 * <p>每租户每用户一行——读位按实际可见的 ID 集合推进。最大时间仅作快速排除。
 *
 * @author sunshixiong
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "user_announcement_cursor", comment = "用户公告读位游标",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_user_announcement_cursor_tenant_user", columnNames = {"tenant_id", "user_id"})
        })
public class UserAnnouncementCursor extends TenantAuditableEntity {

    @Column(name = "user_id", nullable = false, comment = "用户 ID")
    private Long userId;

    @Column(name = "last_read_publish_time", nullable = false,
            comment = "已读到的最大公告 publish_time（含）")
    private LocalDateTime lastReadPublishTime;

    @Column(name = "read_ids", nullable = false, columnDefinition = "text")
    private String readIds = "";

    public Set<Long> receipts() {
        return readIds.isEmpty() ? Set.of() : Arrays.stream(readIds.split(","))
                .map(Long::valueOf).collect(Collectors.toUnmodifiableSet());
    }

    /** 旧快照只能追加回执。只有数据库确认撤回或到期的公告才能移除。 */
    public void acknowledge(Set<Long> visible, Set<Long> retired) {
        var ids = new TreeSet<>(receipts());
        ids.addAll(visible);
        ids.removeAll(retired);
        readIds = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    public static UserAnnouncementCursor initial(Long userId, LocalDateTime time) {
        UserAnnouncementCursor c = new UserAnnouncementCursor();
        c.userId = userId;
        c.lastReadPublishTime = time;
        return c;
    }

    /** 推进游标到 {@code time}（仅当更新更大时）。 */
    public boolean advanceTo(LocalDateTime time) {
        if (time == null || !time.isAfter(this.lastReadPublishTime)) {
            return false;
        }
        this.lastReadPublishTime = time;
        return true;
    }
}
