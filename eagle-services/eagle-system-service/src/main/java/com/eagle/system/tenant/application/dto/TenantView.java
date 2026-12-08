package com.eagle.system.tenant.application.dto;

import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 租户应用层读模型。
 *
 * @param id           主键 ID
 * @param tenantId     租户业务编码
 * @param name         租户名称
 * @param status       租户状态
 * @param domain       自定义域名
 * @param contactName  联系人姓名
 * @param contactPhone 联系人电话
 * @param expireTime   到期时间
 * @param maxMembers   最大成员配额
 * @param createTime   创建时间
 */
public record TenantView(
        @Nullable Long id,
        String tenantId,
        String name,
        TenantStatus status,
        @Nullable String domain,
        @Nullable String contactName,
        @Nullable String contactPhone,
        @Nullable LocalDateTime expireTime,
        @Nullable Integer maxMembers,
        @Nullable LocalDateTime createTime
) {

    /**
     * 从 {@link Tenant} 聚合根构造读模型。
     *
     * @param tenant 租户聚合根
     * @return 租户读模型
     */
    public static TenantView of(Tenant tenant) {
        return new TenantView(
                tenant.getId(),
                tenant.getTenantId(),
                tenant.getName(),
                tenant.getStatus(),
                tenant.getDomain(),
                tenant.getContactName(),
                tenant.getContactPhone(),
                tenant.getExpireTime(),
                tenant.getMaxMembers(),
                tenant.getCreateTime()
        );
    }
}
