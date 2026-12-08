package com.eagle.datajpa.base;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.AbstractAggregateRoot;

/**
 * 支持多租户隔离的聚合根基类（JPA）。
 *
 * <p>在 {@link BaseAggregateRoot} 基础上增加 Hibernate 7 {@link TenantId} 列，
 * 不暴露 {@code setTenantId} public setter，并在 {@code @PrePersist} 阶段执行租户上下文写保护：
 * 多租户开启时缺少租户上下文或处于忽略租户作用域将直接抛出 {@code TENANT_CONTEXT_MISSING}（403）；
 * 多租户关闭时若未赋值则自动填充默认租户 ID。
 *
 * @param <T> 聚合根自身类型
 */
@MappedSuperclass
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class TenantBaseAggregateRoot<T extends AbstractAggregateRoot<T>> extends BaseAggregateRoot<T> {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false, length = 64, comment = "租户 ID")
    private @Nullable String tenantId;

    @PrePersist
    void ensureTenantIdBeforePersist() {
        this.tenantId = TenantEntityGuard.resolveOrValidateTenantId(this.tenantId);
    }
}
