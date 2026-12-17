package com.eagle.system.tenant.domain.model;

import com.eagle.datajpa.base.BaseAggregateRoot;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

@Entity
@Table(name = "sys_tenant_invitation")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantInvitation extends BaseAggregateRoot<TenantInvitation> {
    @Column(nullable = false, length = 64, updatable = false)
    private String tenantId;
    @Column(nullable = false, unique = true, length = 64, updatable = false)
    private String tokenDigest;
    @Getter
    @Column(nullable = false, updatable = false)
    private Long roleId;
    @Getter
    @Column(nullable = false, updatable = false)
    private LocalDateTime expiresAt;
    private boolean revoked;
    private @Nullable Long acceptedBy;

    public TenantInvitation(String tenantId, String tokenDigest, Long roleId, LocalDateTime expiresAt) {
        this.tenantId = tenantId;
        this.tokenDigest = tokenDigest;
        this.roleId = roleId;
        this.expiresAt = expiresAt;
    }

    public void accept(Long accountId, LocalDateTime now) {
        if (revoked || acceptedBy != null || !expiresAt.isAfter(now)) {
            throw TenantErrorCode.INVITATION_UNAVAILABLE.toDomainException();
        }
        acceptedBy = accountId;
    }

    public void revoke() {
        if (acceptedBy != null) {
            throw TenantErrorCode.INVITATION_UNAVAILABLE.toDomainException();
        }
        revoked = true;
    }
}
