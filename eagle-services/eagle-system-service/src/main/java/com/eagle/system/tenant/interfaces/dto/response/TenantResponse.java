package com.eagle.system.tenant.interfaces.dto.response;

import com.eagle.system.tenant.application.dto.TenantView;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 租户响应 DTO。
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
public record TenantResponse(
        @Nullable Long id,
        String tenantId,
        String name,
        String status,
        @Nullable String domain,
        @Nullable String contactName,
        @Nullable String contactPhone,
        @Nullable LocalDateTime expireTime,
        @Nullable Integer maxMembers,
        @Nullable LocalDateTime createTime
) {

    /**
     * 从应用层租户读模型构造响应对象。
     *
     * @param view 租户读模型
     * @return 租户响应 DTO
     */
    public static TenantResponse of(TenantView view) {
        return new TenantResponse(
                view.id(),
                view.tenantId(),
                view.name(),
                view.status().name(),
                view.domain(),
                view.contactName(),
                view.contactPhone(),
                view.expireTime(),
                view.maxMembers(),
                view.createTime()
        );
    }
}
