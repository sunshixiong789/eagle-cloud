package com.eagle.system.log.application.service;

import com.eagle.audit.model.AuditLogEntry;
import com.eagle.common.exception.AppException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.log.application.event.AuthLoginMessage;
import com.eagle.system.log.domain.model.SysLog;
import com.eagle.system.log.domain.model.enums.LogStatus;
import com.eagle.system.log.domain.repository.LogRepository;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;

/**
 * 系统日志记录器。
 *
 * <p>不在方法入口使用声明式 {@code @Transactional}，确保在多租户开启时先将 {@link TenantContextHolder}
 * 绑定到有效租户（登录失败/匿名请求自动回落平台默认租户 {@code "0"}）后再开启 {@code REQUIRES_NEW}
 * 事务与 Hibernate Session，彻底避免 {@code @TenantId} fail-closed 引发 MQ 重试风暴。
 */
@Slf4j
@Service
public class SystemLogApplicationService {

    private static final int TITLE_MAX_LENGTH = 255;
    private static final int USERNAME_MAX_LENGTH = 64;
    private static final int IP_MAX_LENGTH = 50;
    private static final int USER_AGENT_MAX_LENGTH = 500;
    private static final int SERVICE_ID_MAX_LENGTH = 64;

    private static final String AUTH_SERVICE_ID = "eagle-auth-service";
    private static final String EVENT_ID_UNIQUE_CONSTRAINT = "uk_sys_log_event_id";

    private final LogRepository logRepository;
    private final String serviceId;
    private final @Nullable PlatformTransactionManager transactionManager;

    /**
     * 兼容构造器（供无事务管理器单元测试使用）。
     */
    public SystemLogApplicationService(LogRepository logRepository, Environment environment) {
        this(logRepository, environment, Optional.empty());
    }

    @Autowired
    public SystemLogApplicationService(
            LogRepository logRepository,
            Environment environment,
            Optional<PlatformTransactionManager> transactionManager) {
        this.logRepository = logRepository;
        String appName = environment.getProperty("spring.application.name", "unknown");
        this.serviceId = appName.length() <= SERVICE_ID_MAX_LENGTH
                ? appName
                : appName.substring(0, SERVICE_ID_MAX_LENGTH);
        this.transactionManager = transactionManager != null ? transactionManager.orElse(null) : null;
    }

    /**
     * 将审计切面捕获的业务操作写入系统操作日志。
     *
     * @param entry 审计日志条目
     */
    public void recordAudit(AuditLogEntry entry) {
        String effectiveTenantId = resolveEffectiveTenantId(entry.getTenantId());
        TenantContextHolder.runAsTenant(effectiveTenantId, () -> executeInNewTx(() -> {
            String title = joinTitle(entry.getModule(), entry.getAction());
            SysLog operationLog = SysLog.createOperationLog(
                    truncateNonNull(title, TITLE_MAX_LENGTH),
                    parseLong(entry.getOperatorId()),
                    truncate(entry.getOperatorName(), USERNAME_MAX_LENGTH),
                    truncate(entry.getClientIp(), IP_MAX_LENGTH),
                    truncate(entry.getUserAgent(), USER_AGENT_MAX_LENGTH),
                    entry.getRequestArgs(),
                    entry.getResponseData(),
                    entry.getCostMs(),
                    entry.getErrorMessage(),
                    serviceId,
                    entry.isSuccess() ? LogStatus.SUCCESS : LogStatus.FAILURE);
            if (entry.getOccurredAt() != null) {
                operationLog.setCreateTime(entry.getOccurredAt());
            }
            logRepository.save(operationLog);
        }));
    }

    /**
     * 将 auth-service 登录集成事件写入系统登录日志。
     *
     * <p>幂等保障(Mode A):{@code sys_log.event_id} 唯一约束兜底 RabbitMQ / AMQP 至少一次重投递。
     * 当多租户开启但登录事件未绑定租户（如登录失败或新注册无租户用户）时，归入平台默认租户 {@code "0"} 落库。
     *
     * @param event 登录日志事件
     */
    public void recordLogin(AuthLoginMessage event) {
        String effectiveTenantId = resolveEffectiveTenantId(event.getTenantId());
        TenantContextHolder.runAsTenant(effectiveTenantId, () -> executeInNewTx(() -> {
            String eventId = event.getEventId();
            if (eventId != null && logRepository.existsByEventId(eventId)) {
                log.info("idempotent skip login log, eventId={}", eventId);
                return;
            }
            SysLog loginLog = SysLog.createLoginLog(
                    event.isSuccess() ? "用户登录成功" : "用户登录失败",
                    eventId,
                    event.getAccountId(),
                    truncate(event.getUsername(), USERNAME_MAX_LENGTH),
                    truncate(event.getIp(), IP_MAX_LENGTH),
                    truncate(event.getUserAgent(), USER_AGENT_MAX_LENGTH),
                    event.getFailReason(),
                    AUTH_SERVICE_ID,
                    event.isSuccess() ? LogStatus.SUCCESS : LogStatus.FAILURE);
            if (event.getOccurredOn() != null) {
                loginLog.setCreateTime(event.getOccurredOn());
            }
            try {
                logRepository.save(loginLog);
            } catch (DataIntegrityViolationException ex) {
                if (eventId != null && isEventIdUniqueConstraintViolation(ex)) {
                    log.info("idempotent skip login log on conflict, eventId={}", eventId);
                    return;
                }
                throw ex;
            }
        }));
    }

    private void executeInNewTx(Runnable action) {
        if (transactionManager == null) {
            action.run();
            return;
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.executeWithoutResult(status -> action.run());
    }

    private String resolveEffectiveTenantId(@Nullable String preferredTenantId) {
        if (!TenantRuntime.isEnabled()) {
            return TenantRuntime.getDefaultTenantId();
        }
        String validatedPreferred = normalizeValidTenantId(preferredTenantId);
        if (validatedPreferred != null) {
            return validatedPreferred;
        }
        String validatedCurrent = normalizeValidTenantId(TenantContextHolder.getTenantId());
        if (validatedCurrent != null) {
            return validatedCurrent;
        }
        return TenantRuntime.getDefaultTenantId();
    }

    private @Nullable String normalizeValidTenantId(@Nullable String rawTenantId) {
        if (rawTenantId == null || rawTenantId.isBlank()) {
            return null;
        }
        try {
            return TenantIdValidator.validate(rawTenantId);
        } catch (AppException ex) {
            log.warn("Invalid tenantId in system log recording, falling back: value={}", rawTenantId);
            return null;
        }
    }

    private String joinTitle(@Nullable String module, @Nullable String action) {
        if (module == null || module.isBlank()) {
            return action != null ? action : "系统操作";
        }
        if (action == null || action.isBlank()) {
            return module;
        }
        return module + " - " + action;
    }

    private @Nullable Long parseLong(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException ex) {
            log.debug("audit operatorId not a Long, value={}", value);
            return null;
        }
    }

    private @Nullable String truncate(@Nullable String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return truncateNonNull(value, maxLength);
    }

    private String truncateNonNull(String value, int maxLength) {
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private boolean isEventIdUniqueConstraintViolation(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains(EVENT_ID_UNIQUE_CONSTRAINT)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
