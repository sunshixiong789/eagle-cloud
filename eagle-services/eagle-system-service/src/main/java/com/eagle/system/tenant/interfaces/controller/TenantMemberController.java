package com.eagle.system.tenant.interfaces.controller;

import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.application.service.TenantMemberApplicationService;
import com.eagle.system.tenant.interfaces.dto.request.AddTenantMemberRequest;
import com.eagle.system.tenant.interfaces.dto.request.UpdateTenantMemberRolesRequest;
import com.eagle.system.tenant.interfaces.dto.response.TenantMemberResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 当前租户成员管理控制器，按当前请求绑定租户上下文执行成员增删与角色调整。
 */
@Tag(name = "租户成员管理", description = "当前租户下的成员列表、邀请加入、角色调整与移除")
@RestController
@RequestMapping("/api/tenant/members")
@RequiredArgsConstructor
@PreAuthorize("hasRole('admin')")
public class TenantMemberController {

    private final TenantMemberApplicationService tenantMemberApplicationService;

    /**
     * 分页查询当前租户下的成员列表。
     *
     * @param pageable 分页参数
     * @return 成员分页响应
     */
    @Operation(summary = "查询当前租户成员列表", description = "分页查询当前租户上下文下的所有成员及其角色 ID",
            responses = {
                    @ApiResponse(responseCode = "200", description = "查询成功"),
                    @ApiResponse(responseCode = "403", description = "TENANT_CONTEXT_MISSING(17003)")
            })
    @GetMapping
    public Page<TenantMemberResponse> listMembers(
            @ParameterObject
            @Parameter(description = "分页参数（page=页码从0开始, size=每页条数, sort=排序字段）")
            @PageableDefault Pageable pageable) {
        return tenantMemberApplicationService.listMembers(resolveCurrentTenantId(), pageable)
                .map(TenantMemberResponse::of);
    }

    /**
     * 将已有账号加入当前租户并分配初始角色。
     *
     * @param request 添加成员请求
     * @return 新增成员响应
     */
    @Operation(summary = "添加租户成员", description = "将指定认证账号加入当前租户并绑定角色",
            responses = {
                    @ApiResponse(responseCode = "201", description = "添加成功"),
                    @ApiResponse(responseCode = "400", description = "TENANT_MEMBER_LIMIT_EXCEEDED(41011)"),
                    @ApiResponse(responseCode = "403", description = "TENANT_CONTEXT_MISSING(17003) / TENANT_ROLE_SCOPE_MISMATCH(41013)"),
                    @ApiResponse(responseCode = "404", description = "TENANT_NOT_FOUND(41001)"),
                    @ApiResponse(responseCode = "409", description = "TENANT_MEMBER_ALREADY_EXISTS(41008)")
            })
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TenantMemberResponse addMember(@Valid @RequestBody AddTenantMemberRequest request) {
        return TenantMemberResponse.of(
                tenantMemberApplicationService.addMember(resolveCurrentTenantId(), request.toCommand()));
    }

    /**
     * 调整当前租户内指定成员的角色与 Owner 标识。
     *
     * @param accountId 认证账号 ID
     * @param request   更新角色请求
     * @return 更新后的成员响应
     */
    @Operation(summary = "更新租户成员角色", description = "替换成员在当前租户内的角色集合并可选调整 Owner 标识",
            responses = {
                    @ApiResponse(responseCode = "200", description = "更新成功"),
                    @ApiResponse(responseCode = "400", description = "TENANT_LAST_OWNER_PROTECTED(41010) / TENANT_MEMBER_LIMIT_EXCEEDED(41011)"),
                    @ApiResponse(responseCode = "403", description = "TENANT_CONTEXT_MISSING(17003) / TENANT_ROLE_SCOPE_MISMATCH(41013)"),
                    @ApiResponse(responseCode = "404", description = "TENANT_MEMBER_NOT_FOUND(41007)")
            })
    @PutMapping("/{accountId}/roles")
    public TenantMemberResponse updateMemberRoles(
            @Parameter(description = "认证账号 ID") @PathVariable Long accountId,
            @Valid @RequestBody UpdateTenantMemberRolesRequest request) {
        return TenantMemberResponse.of(
                tenantMemberApplicationService.updateMemberRoles(
                        resolveCurrentTenantId(), accountId, request.toCommand()));
    }

    /**
     * 将成员移出当前租户。
     *
     * @param accountId 认证账号 ID
     */
    @Operation(summary = "移除租户成员", description = "将指定账号移出当前租户（禁止移除最后一名活跃 Owner）",
            responses = {
                    @ApiResponse(responseCode = "204", description = "移除成功"),
                    @ApiResponse(responseCode = "400", description = "TENANT_LAST_OWNER_PROTECTED(41010)"),
                    @ApiResponse(responseCode = "403", description = "TENANT_CONTEXT_MISSING(17003)"),
                    @ApiResponse(responseCode = "404", description = "TENANT_MEMBER_NOT_FOUND(41007)")
            })
    @DeleteMapping("/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@Parameter(description = "认证账号 ID") @PathVariable Long accountId) {
        tenantMemberApplicationService.removeMember(resolveCurrentTenantId(), accountId);
    }

    private static String resolveCurrentTenantId() {
        if (!TenantRuntime.isEnabled()) {
            return TenantRuntime.getDefaultTenantId();
        }
        String tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }
        return tenantId;
    }
}
