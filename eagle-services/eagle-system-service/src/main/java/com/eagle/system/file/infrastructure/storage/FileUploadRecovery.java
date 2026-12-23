package com.eagle.system.file.infrastructure.storage;

import java.time.Clock;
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
    private final Clock clock;

    @Scheduled(scheduler = "fileRecoveryScheduler", fixedDelayString = "${eagle.file.recovery-delay:PT1M}")
    public void retryPendingUploads() {
        LocalDateTime now = LocalDateTime.now(clock);
        var tasks = TenantContextHolder.runIgnoringTenant(
                () -> pending.findDue(now, PageRequest.of(0, 32)));
        for (var task : tasks) {
            try {
                TenantContextHolder.runAsTenant(task.getTenantId(), () -> files.retryUpload(task.getFileId()));
            } catch (RuntimeException ex) {
                log.warn("文件上传重试失败，保留暂存记录: fileId={}，原因={}", task.getFileId(), ex.getClass().getSimpleName());
            }
        }
        var exhausted = TenantContextHolder.runIgnoringTenant(
                () -> pending.findExhaustedDue(now, PageRequest.of(0, 32)));
        for (var task : exhausted) {
            try {
                TenantContextHolder.runAsTenant(task.getTenantId(),
                        () -> files.retainUploadIfTenantClosed(task.getFileId()));
            } catch (RuntimeException ex) {
                log.warn("收口已关闭租户的耗尽上传失败: fileId={}，原因={}", task.getFileId(), ex.getClass().getSimpleName());
            }
        }
    }
}
