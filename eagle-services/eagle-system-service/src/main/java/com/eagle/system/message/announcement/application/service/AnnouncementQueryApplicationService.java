package com.eagle.system.message.announcement.application.service;

import com.eagle.system.message.domain.port.MessageWriteGuard;
import com.eagle.common.util.CacheLoadBudget;
import com.eagle.system.message.announcement.application.dto.AnnouncementSnapshot;
import com.eagle.system.message.announcement.application.dto.UserAnnouncementItem;
import com.eagle.system.message.announcement.application.port.AnnouncementCachePort;
import com.eagle.system.message.announcement.domain.model.UserAnnouncementCursor;
import com.eagle.system.message.announcement.domain.repository.UserAnnouncementCursorRepository;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

/**
 * 公告查询服务（用户视角）。
 *
 * <p>读取链路：Redis active 列表 → 内存过滤受众（按 roles/tags） →
 * 与用户游标比对算已读。缓存未命中时从数据库读取。
 *
 * <p>受众解析依赖调用方传入的 {@code userRoles} / {@code userTags} 集合——
 * 来源应为安全上下文（{@code SecurityUtils}），由 Controller 装配。
 *
 * @author sunshixiong
 */
@Slf4j
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AnnouncementQueryApplicationService {

    private final CacheLoadBudget cursorLoads = new CacheLoadBudget(4);
    private final AnnouncementCachePort announcementCache;
    private final UserAnnouncementCursorRepository cursorRepository;
    private final MessageWriteGuard writes;
    private final Clock clock;

    @Autowired
    public AnnouncementQueryApplicationService(AnnouncementCachePort announcementCache,
            UserAnnouncementCursorRepository cursorRepository, MessageWriteGuard writes) {
        this(announcementCache, cursorRepository, writes, Clock.systemDefaultZone());
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    /** 当前用户应见公告（按 publish_time 降序），含已读标记。 */
    @Transactional(readOnly = true)
    public List<UserAnnouncementItem> listForUser(Long userId, Set<String> userRoles, Set<String> userTags) {
        List<AnnouncementSnapshot> visible = filterVisible(userRoles, userTags, now());
        LocalDateTime cursor = resolveCursor(userId);
        return visible.stream()
                .sorted((a, b) -> b.publishTime().compareTo(a.publishTime()))
                .map(s -> new UserAnnouncementItem(s, !s.publishTime().isAfter(cursor)))
                .toList();
    }

    /** 当前用户的未读公告数。 */
    @Transactional(readOnly = true)
    public long countUnread(Long userId, Set<String> userRoles, Set<String> userTags) {
        List<AnnouncementSnapshot> visible = filterVisible(userRoles, userTags, now());
        LocalDateTime cursor = resolveCursor(userId);
        return visible.stream()
                .filter(s -> s.publishTime().isAfter(cursor))
                .count();
    }

    /**
     * 推进当前用户游标到最新一条可见公告的 publish_time。
     *
     * <p>没有可见公告时不写游标。已有游标只能前进，不能以请求时间替代发布时间。
     */
    @Transactional
    public void markAllRead(Long userId, Set<String> userRoles, Set<String> userTags) {
        writes.requireWritable();
        var asOf = now();
        List<AnnouncementSnapshot> visible = filterVisible(userRoles, userTags, asOf);
        if (visible.isEmpty()) {
            return;
        }
        LocalDateTime maxPublishTime = visible.stream()
                .map(AnnouncementSnapshot::publishTime)
                .max(LocalDateTime::compareTo)
                .orElseThrow();

        UserAnnouncementCursor cursor = cursorRepository.findByUserId(userId)
                .orElseGet(() -> UserAnnouncementCursor.initial(userId, maxPublishTime));
        cursor.advanceTo(maxPublishTime);
        cursorRepository.save(cursor);
        announcementCache.setCursor(userId, cursor.getLastReadPublishTime());
        log.info("user announcement cursor advanced: userId={}, time={}", userId, cursor.getLastReadPublishTime());
    }

    private List<AnnouncementSnapshot> filterVisible(Set<String> userRoles, Set<String> userTags,
                                                     LocalDateTime asOf) {
        Set<String> roles = userRoles == null ? Set.of() : userRoles;
        Set<String> tags = userTags == null ? Set.of() : userTags;
        // 一个请求只取一次时间。快照可能跨越到期点，命中和回源均按数据库的左闭右开区间判断。
        return announcementCache.loadActive(asOf).stream()
                .filter(s -> !s.publishTime().isAfter(asOf) && (s.expireTime() == null || s.expireTime().isAfter(asOf)))
                .filter(s -> isVisibleTo(s, roles, tags))
                .toList();
    }

    private boolean isVisibleTo(AnnouncementSnapshot s, Set<String> userRoles, Set<String> userTags) {
        return switch (s.targetType()) {
            case ALL -> true;
            case ROLE -> com.eagle.system.message.announcement.domain.model.TargetFilter
                    .fromJson(s.targetFilterJson()).matchesRoles(userRoles);
            case TAG -> com.eagle.system.message.announcement.domain.model.TargetFilter
                    .fromJson(s.targetFilterJson()).matchesTags(userTags);
        };
    }

    /**
     * 取用户游标——优先 Redis；缓存未命中回 DB；都没有则视为 epoch 起点（=全部未读）。
     */
    private LocalDateTime resolveCursor(Long userId) {
        LocalDateTime cached = announcementCache.getCursor(userId);
        if (cached != null) {
            return cached;
        }
        long started = System.nanoTime();
        LocalDateTime fromDb = cursorLoads.load(() -> cursorRepository.findByUserId(userId)
                .map(UserAnnouncementCursor::getLastReadPublishTime)
                .orElse(LocalDateTime.of(1970, 1, 1, 0, 0)));
        // 慢查询不回填，避免将过期前的旧快照重新延长一个完整窗口。
        if (System.nanoTime() - started < java.util.concurrent.TimeUnit.SECONDS.toNanos(1)) {
            announcementCache.setCursor(userId, fromDb);
        }
        return fromDb;
    }
}
