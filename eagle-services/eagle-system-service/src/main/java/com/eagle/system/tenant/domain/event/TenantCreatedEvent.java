package com.eagle.system.tenant.domain.event;

import com.eagle.common.event.BaseEvent;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * 租户创建成功领域事件。
 *
 * <p>由 {@code Tenant.create(...)} 注册，仅在当前服务进程内传递，供非关键旁路扩展监听
 * （默认角色预置与初始所有者 {@code admin} 角色绑定已由 {@code TenantRoleProvisioningPort}
 * 在租户创建事务内同步原子完成）。
 */
@Getter
@Setter
@NoArgsConstructor
public class TenantCreatedEvent extends BaseEvent {

    private String createdTenantId = "";

    private @Nullable Long ownerAccountId;

    /**
     * 构造租户创建成功领域事件。
     *
     * @param createdTenantId 新创建的租户编码
     * @param ownerAccountId  可选的租户初始所有者账号 ID
     */
    public TenantCreatedEvent(String createdTenantId, @Nullable Long ownerAccountId) {
        super();
        this.createdTenantId = createdTenantId;
        this.ownerAccountId = ownerAccountId;
    }
}
