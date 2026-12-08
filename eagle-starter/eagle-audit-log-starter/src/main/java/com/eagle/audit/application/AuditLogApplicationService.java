package com.eagle.audit.application;

import com.eagle.audit.interfaces.dto.AuditLogQueryRequest;
import com.eagle.audit.interfaces.dto.AuditLogResponse;
import com.eagle.audit.model.AuditLogRecord;
import com.eagle.audit.repository.AuditLogRepository;
import com.eagle.audit.repository.AuditLogSpecification;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ClassUtils;

import java.util.Objects;
import java.util.Optional;

/**
 * 审计日志应用服务:分页查询 + 详情。
 *
 * @author eagle
 */
@RequiredArgsConstructor
public class AuditLogApplicationService {

    private static final boolean SECURITY_PRESENT = ClassUtils.isPresent(
            "org.springframework.security.core.context.SecurityContextHolder",
            AuditLogApplicationService.class.getClassLoader());

    private final AuditLogRepository repository;

    @Transactional(readOnly = true)
    public Page<AuditLogResponse> query(AuditLogQueryRequest request, Pageable pageable) {
        String effectiveTenantId = resolveQueryTenantId(request);
        Specification<AuditLogRecord> spec = Specification
                .where(AuditLogSpecification.tenantIdEquals(effectiveTenantId))
                .and(AuditLogSpecification.moduleEquals(request.getModule()))
                .and(AuditLogSpecification.actionLike(request.getAction()))
                .and(AuditLogSpecification.operatorIdEquals(request.getOperatorId()))
                .and(AuditLogSpecification.operatorNameLike(request.getOperatorName()))
                .and(AuditLogSpecification.successEquals(request.getSuccess()))
                .and(AuditLogSpecification.occurredBetween(request.getStartTime(), request.getEndTime()));
        return repository.findAll(spec, pageable).map(AuditLogResponse::from);
    }

    @Transactional(readOnly = true)
    public Optional<AuditLogResponse> getById(Long id) {
        return repository.findById(id)
                .filter(this::isAccessible)
                .map(AuditLogResponse::from);
    }

    private @Nullable String resolveQueryTenantId(AuditLogQueryRequest request) {
        if (!TenantRuntime.isEnabled() || isSuperAdmin() || TenantContextHolder.isIgnoreTenant()) {
            return request.getTenantId();
        }
        return resolveCurrentBoundTenantOrUnbound();
    }

    private boolean isAccessible(AuditLogRecord record) {
        if (!TenantRuntime.isEnabled() || isSuperAdmin() || TenantContextHolder.isIgnoreTenant()) {
            return true;
        }
        return resolveCurrentBoundTenantOrUnbound().equals(record.getTenantId());
    }

    private static String resolveCurrentBoundTenantOrUnbound() {
        String tenantId = TenantContextHolder.getTenantId();
        return (tenantId != null && !tenantId.isBlank()) ? tenantId : TenantContextHolder.UNBOUND_TENANT_ID;
    }

    private static boolean isSuperAdmin() {
        return SECURITY_PRESENT && SecurityContextRoleBridge.isSuperAdmin();
    }

    /**
     * 懒加载 Spring Security 上下文判定超级管理员，保持 spring-security 依赖可选。
     */
    private static final class SecurityContextRoleBridge {

        private static final String SUPER_ADMIN_ROLE = "ROLE_super_admin";

        private static boolean isSuperAdmin() {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated()) {
                return false;
            }
            return auth.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .filter(Objects::nonNull)
                    .anyMatch(SUPER_ADMIN_ROLE::equals);
        }
    }
}
