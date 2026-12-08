package com.eagle.system.tenant.domain.event;

import com.eagle.common.event.BaseEvent;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 租户创建成功领域事件。
 *
 * <p>由 {@code Tenant.create(...)} 注册，供 {@code userrole} 等下游模块在事务提交前/提交后
 * 监听并为新租户预置默认角色及初始化所有者权限。仅在当前服务进程内传递，不发布至 MQ。
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantCreatedEvent extends BaseEvent {

    private String tenantId = "";

    private @Nullable Long ownerAccountId;

    /**
     * 构造租户创建成功领域事件。
     *
     * @param tenantId       新创建的租户编码
     * @param ownerAccountId 可选的租户初始所有者账号 ID
     */
    public TenantCreatedEvent(String tenantId, @Nullable Long ownerAccountId) {
        super();
        this.tenantId = tenantId;
        this.ownerAccountId = ownerAccountId;
    }
}
