package com.eagle.system.file.infrastructure.storage;

import java.util.Map;
import java.time.Duration;
import java.time.Instant;
import com.eagle.common.alert.AlertEvent;
import com.eagle.common.alert.AlertSeverity;
import com.eagle.common.alert.AlertService;
import org.springframework.beans.factory.ObjectProvider;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.system.file.application.service.FileApplicationService;
import com.eagle.system.file.domain.repository.PendingFileUploadRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** 扫描只读取任务标识，重放时恢复所属租户并逐个加载文件。 */
@Component
@Slf4j
@RequiredArgsConstructor
class FileUploadRecovery {

    private final PendingFileUploadRepository pending;
    private final FileApplicationService files;
    private final ObjectProvider<AlertService> alerts;
    private boolean alerted;

    @Scheduled(fixedDelayString = "${eagle.file.recovery-delay:PT1M}")
    public void retryPendingUploads() {
        reportExhaustion();
        var tasks = TenantContextHolder.runIgnoringTenant(
                () -> pending.findDue(LocalDateTime.now(), PageRequest.of(0, 32)));
        for (var task : tasks) {
            try {
                TenantContextHolder.runAsTenant(task.getTenantId(), () -> files.retryUpload(task.getFileId()));
            } catch (RuntimeException ex) {
                log.warn("文件上传重试失败，保留暂存记录: fileId={}，原因={}", task.getFileId(), ex.getClass().getSimpleName());
            }
        }
    }

    private void reportExhaustion() {
        var now = LocalDateTime.now();
        var oldest = TenantContextHolder.runIgnoringTenant(() -> pending.oldestExhausted(now));
        long age = oldest.map(time -> Math.max(0, Duration.between(time, now).toSeconds())).orElse(0L);
        if (oldest.isPresent()) {
            log.warn("文件恢复需要人工处理 oldestSeconds={}", age);
        }
        if (alerted == oldest.isPresent()) {
            return;
        }
        String message = alerted ? "耗尽的文件恢复任务已清空" : "文件自动恢复耗尽";
        try {
            alerts.ifAvailable(service -> service.send(new AlertEvent(oldest.isPresent() ? AlertSeverity.ERROR
                    : AlertSeverity.INFO, "file", "upload-recovery", message, message,
                    Map.of("oldestSeconds", Long.toString(age)), null, Instant.now())));
            alerted = oldest.isPresent();
        } catch (RuntimeException ex) {
            log.warn("文件恢复告警失败，下轮重试 reason={}", ex.getClass().getSimpleName());
        }
    }
}
