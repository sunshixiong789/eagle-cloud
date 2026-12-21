package com.eagle.system.message.announcement.infrastructure;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.system.message.announcement.application.service.AnnouncementAdminApplicationService;
import com.eagle.system.message.announcement.domain.repository.AnnouncementRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** 每个副本均可扫描，实际发布由租户内的短事务互斥完成。 */
@Component
@Slf4j
@RequiredArgsConstructor
class AnnouncementPublicationJob {

    private final AnnouncementRepository repository;
    private final AnnouncementAdminApplicationService publications;
    private long after;

    @Scheduled(scheduler = "publicationScheduler", fixedDelay = 1000)
    public void publishDue() {
        var batch = TenantContextHolder.runIgnoringTenant(
                () -> repository.findDue(LocalDateTime.now(), after, PageRequest.of(0, 64)));
        for (var item : batch) {
            try {
                TenantContextHolder.runAsTenant(item.getTenantId(), () -> publications.activate(item.getId()));
            } catch (RuntimeException ex) {
                log.warn("预约公告处理失败，下轮重试 id={} 原因={}", item.getId(), ex.getClass().getSimpleName());
            }
        }
        after = batch.size() < 64 ? 0 : batch.getLast().getId();
    }
}
