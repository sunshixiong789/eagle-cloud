package com.eagle.system.tenant.interfaces.controller;

import com.eagle.common.dto.EagleUser;
import com.eagle.system.tenant.application.service.TenantApplicationService;
import com.eagle.system.tenant.query.TenantOptionView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 当前用户可用租户列表控制器（任意已认证账号可调用，不依赖当前绑定租户）。
 */
@Tag(name = "我的租户", description = "查询当前账号已加入的可用租户列表")
@RestController
@RequestMapping("/api/tenants/mine")
@RequiredArgsConstructor
public class MyTenantController {

    private final TenantApplicationService tenantApplicationService;

    /**
     * 查询当前登录账号已加入且状态可用的租户列表。
     *
     * @param principal 当前认证用户主体
     * @return 可选租户列表
     */
    @Operation(summary = "查询我的租户列表", description = "返回当前登录账号所属的可用租户，供登录选租户与切换器展示")
    @GetMapping
    public List<TenantOptionView> listMyTenants(@AuthenticationPrincipal @Nullable EagleUser principal) {
        Long accountId = requireAccountId(principal);
        String currentTenantId = principal != null ? principal.getTenantId() : null;
        return tenantApplicationService.listMyTenants(accountId, currentTenantId);
    }

    private static Long requireAccountId(@Nullable EagleUser principal) {
        Long accountId = principal != null ? principal.getId() : null;
        if (accountId == null) {
            throw new AuthenticationCredentialsNotFoundException("未登录或缺少用户身份信息");
        }
        return accountId;
    }
}
