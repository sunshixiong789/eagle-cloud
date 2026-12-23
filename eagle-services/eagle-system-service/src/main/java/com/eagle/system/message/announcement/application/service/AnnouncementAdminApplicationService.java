package com.eagle.system.message.announcement.application.service;

import com.eagle.system.message.domain.port.MessageWriteGuard;
import com.eagle.system.message.announcement.application.command.PublishAnnouncementCommand;
import com.eagle.system.message.announcement.domain.model.Announcement;
import com.eagle.system.message.announcement.domain.model.TargetType;
import com.eagle.system.message.announcement.domain.repository.AnnouncementRepository;
import com.eagle.system.message.announcement.domain.model.AnnouncementErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 公告后台管理服务（发布/撤回/列表）。
 *
 * <p>发布与撤回均在数据库事务提交后由事件监听器完成后续动作：
 * <ol>
 *   <li>持久化到 DB（事务中）</li>
 *   <li>事务提交后由 {@code AnnouncementCacheEvictionListener} 主动失效 Redis 缓存</li>
 *   <li>发布时注册 {@code AnnouncementPublishedEvent}，事务提交后触发跨实例 WebSocket 广播</li>
 * </ol>
 *
 * @author sunshixiong
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnouncementAdminApplicationService {

    private final AnnouncementRepository announcementRepository;
    private final MessageWriteGuard writes;

    @Transactional
    public Announcement publish(PublishAnnouncementCommand cmd) {
        writes.requireWritable();
        // 仅限制新发布，历史 TAG 快照仍可读取、撤回。
        if (cmd.targetType() == TargetType.TAG) {
            throw AnnouncementErrorCode.TAG_UNAVAILABLE.toDomainException();
        }
        var filter = cmd.targetFilter();
        if (cmd.targetType() == TargetType.ROLE && (filter == null || filter.roles().isEmpty()
                || filter.roles().stream().anyMatch(role -> role.isBlank() || !role.equals(role.strip())))) {
            throw AnnouncementErrorCode.ROLE_REQUIRED.toDomainException();
        }
        LocalDateTime now = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        LocalDateTime publishTime = cmd.publishTime() == null ? now : cmd.publishTime();
        Announcement a = Announcement.publish(
                cmd.category(), cmd.title(), cmd.content(),
                cmd.targetType(), cmd.targetFilter(),
                publishTime, cmd.expireTime(), now
        );
        Announcement saved = announcementRepository.save(a);
        // 广播与缓存失效事件由 Announcement#onPostPersist (@PostPersist) 注册，Spring Data 在 save() 期间发布——
        // 不能在此 save 之后手动 registerEvent，那样发生在事件抽取之后会永不发布。
        log.info("announcement published: id={}, category={}, target={}, publishTime={}",
                saved.getId(), saved.getCategory(), saved.getTargetType(), publishTime);
        return saved;
    }

    @Transactional
    public void revoke(Long announcementId) {
        writes.requireWritable();
        Announcement a = announcementRepository.lockForPublication(announcementId)
                .orElseThrow(() -> AnnouncementErrorCode.ANNOUNCEMENT_NOT_FOUND.toNotFoundException());
        a.revoke();
        announcementRepository.save(a);
        log.info("announcement revoked: id={}", announcementId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void activate(Long id) {
        var state = writes.lockAndCheck();
        LocalDateTime now = LocalDateTime.now();
        if (state == MessageWriteGuard.State.CLOSED) {
            announcementRepository.lockForPublication(id).ifPresent(announcement -> {
                if (announcement.cancelPendingPublication()) {
                    announcementRepository.save(announcement);
                }
            });
            return;
        }
        if (state != MessageWriteGuard.State.WRITABLE) {
            // 租户暂时冻结或过期时：若预约公告本身已过期或撤回则直接收口，否则静默跳过等待恢复，避免每秒抛异常回滚。
            announcementRepository.lockForPublication(id).ifPresent(announcement -> {
                if (!announcement.isActiveAt(now) && announcement.cancelPendingPublication()) {
                    announcementRepository.save(announcement);
                }
            });
            return;
        }
        announcementRepository.lockForPublication(id).ifPresent(announcement -> {
            if (announcement.activateIfDue(now)) {
                announcementRepository.save(announcement);
            }
        });
    }

    @Transactional(readOnly = true)
    public Page<Announcement> listAll(Pageable pageable) {
        return announcementRepository.findAllByOrderByPublishTimeDesc(pageable);
    }
}
