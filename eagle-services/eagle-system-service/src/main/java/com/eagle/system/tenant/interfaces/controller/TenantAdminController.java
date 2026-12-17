package com.eagle.system.tenant.interfaces.controller;

import com.eagle.common.dto.StablePage;
import org.springframework.web.bind.annotation.RequestParam;
import com.eagle.system.tenant.interfaces.dto.response.TenantMemberResponse;
import com.eagle.system.tenant.application.service.TenantApplicationService;
import com.eagle.system.tenant.interfaces.dto.request.CreateTenantRequest;
import com.eagle.system.tenant.interfaces.dto.request.UpdateTenantRequest;
import com.eagle.system.tenant.interfaces.dto.response.TenantResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台租户管理控制器，仅平台超级管理员（单租户模式兼容 admin）可访问。
 */
@Tag(name = "租户管理", description = "平台租户创建、查询、更新及启停管理")
@RestController
@RequestMapping("/api/tenants")
@RequiredArgsConstructor
@PreAuthorize("@eagleAuthz.isPlatformAdmin()")
public class TenantAdminController {

    private final TenantApplicationService tenantApplicationService;

    @GetMapping("/{tenantId}/lifecycle")
    public TenantApplicationService.Lifecycle lifecycle(@PathVariable String tenantId) {
        return tenantApplicationService.lifecycle(tenantId);
    }

    @PostMapping("/{tenantId}/lifecycle/{action}")
    public TenantApplicationService.Lifecycle transition(@PathVariable String tenantId,
            @PathVariable TenantApplicationService.Transition action) {
        return tenantApplicationService.transition(tenantId, action);
    }

    public record Renewal(@jakarta.validation.constraints.NotNull java.time.LocalDateTime until) {}

    @PostMapping("/{tenantId}/renew")
    public TenantApplicationService.Lifecycle renew(@PathVariable String tenantId, @Valid @RequestBody Renewal request) {
        return tenantApplicationService.renew(tenantId, request.until());
    }

    /**
     * 创建租户。
     *
     * @param request 创建租户请求
     * @return 新建租户响应
     */
    @Operation(summary = "创建租户", description = "创建新的业务租户，可选指定初始所有者账号")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TenantResponse createTenant(@Valid @RequestBody CreateTenantRequest request) {
        return TenantResponse.of(tenantApplicationService.createTenant(request.toCommand()));
    }

    /**
     * 分页查询租户列表。
     *
     * @param pageable 分页参数
     * @return 租户分页响应
     */
    @Operation(summary = "查询租户列表", description = "分页查询平台内所有租户")
    @GetMapping
    public Page<TenantResponse> listTenants(
            @ParameterObject
            @Parameter(description = "分页参数（page=页码从0开始, size=每页条数, sort=排序字段）")
            @PageableDefault Pageable pageable) {
        return tenantApplicationService.listTenants(pageable).map(TenantResponse::of);
    }

    /**
     * 查询租户详情。
     *
     * @param tenantId 租户业务编码
     * @return 租户响应
     */
    @Operation(summary = "查询租户详情", description = "按租户业务编码获取租户详细信息")
    @GetMapping("/{tenantId}")
    public TenantResponse getTenant(@Parameter(description = "租户业务编码") @PathVariable String tenantId) {
        return TenantResponse.of(tenantApplicationService.getTenant(tenantId));
    }

    /**
     * 更新租户信息、配额与有效期。
     *
     * @param tenantId 租户业务编码
     * @param request  更新请求
     * @return 更新后的租户响应
     */
    @Operation(summary = "更新租户信息", description = "修改租户名称、域名、联系人、有效期或成员配额")
    @PutMapping("/{tenantId}")
    public TenantResponse updateTenant(
            @Parameter(description = "租户业务编码") @PathVariable String tenantId,
            @Valid @RequestBody UpdateTenantRequest request) {
        return TenantResponse.of(tenantApplicationService.updateTenant(tenantId, request.toCommand()));
    }

    /**
     * 停用租户。
     *
     * @param tenantId 租户业务编码
     */
    @Operation(summary = "停用租户", description = "停用指定业务租户（默认租户 0 受保护）")
    @PostMapping("/{tenantId}/suspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void suspendTenant(@Parameter(description = "租户业务编码") @PathVariable String tenantId) {
        tenantApplicationService.suspendTenant(tenantId);
    }

    /**
     * 启用租户。
     *
     * @param tenantId 租户业务编码
     */
    @Operation(summary = "启用租户", description = "恢复启用已停用的租户")
    @PostMapping("/{tenantId}/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void activateTenant(@Parameter(description = "租户业务编码") @PathVariable String tenantId) {
        tenantApplicationService.activateTenant(tenantId);
    }

    @GetMapping("/page")
    public StablePage<TenantResponse> page(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size, @RequestParam(defaultValue = "id,asc") String sort) {
        return StablePage.of(tenantApplicationService.listTenants(
                StablePage.request(page, size, sort, java.util.Set.of("id", "tenantId"))).map(TenantResponse::of));
    }

    @GetMapping("/{tenantId}/members/export")
    public StablePage<TenantMemberResponse> export(@PathVariable String tenantId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size, @RequestParam(defaultValue = "id,asc") String sort) {
        return StablePage.of(tenantApplicationService.exportMembers(tenantId,
                StablePage.request(page, size, sort, java.util.Set.of("id", "accountId"))).map(TenantMemberResponse::of));
    }
}
