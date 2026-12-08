package com.eagle.datajpa.base;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

/**
 * 支持多租户隔离的轻量独立实体基类（JPA）。
 *
 * <p>在 {@link AuditableEntity} 基础上增加 Hibernate 7 {@link TenantId} 列，
 * 不暴露 {@code setTenantId} public setter，并在 {@code @PrePersist} 阶段执行租户上下文写保护。
 */
@MappedSuperclass
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class TenantAuditableEntity extends AuditableEntity {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false, length = 64, comment = "租户 ID")
    private @Nullable String tenantId;

    @PrePersist
    void ensureTenantIdBeforePersist() {
        this.tenantId = TenantEntityGuard.resolveOrValidateTenantId(this.tenantId);
    }
}
