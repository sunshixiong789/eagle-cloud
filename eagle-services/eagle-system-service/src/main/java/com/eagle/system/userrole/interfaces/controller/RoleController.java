package com.eagle.system.userrole.interfaces.controller;

import com.eagle.system.userrole.domain.model.enums.DataScope;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import com.eagle.common.dto.StablePage;
import org.springframework.web.bind.annotation.RequestParam;
import com.eagle.system.userrole.application.service.RoleApplicationService;
import com.eagle.system.userrole.interfaces.dto.request.CreateRoleRequest;
import com.eagle.system.userrole.interfaces.dto.request.RoleQueryRequest;
import com.eagle.system.userrole.interfaces.dto.request.UpdateRoleRequest;
import com.eagle.system.userrole.interfaces.dto.response.RoleResponse;
import com.eagle.system.userrole.interfaces.dto.response.UserResponse;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 角色管理控制器
 *
 * @author sunshixiong
 */
@Tag(name = "角色管理", description = "角色的增删改查及状态管理")
@RestController
@RequestMapping("roles")
@RequiredArgsConstructor
public class RoleController {

    private final RoleApplicationService roleApplicationService;

    @Operation(summary = "创建角色", description = "角色编码在租户内唯一")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "创建成功")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409",
            description = "ROLE_CODE_EXISTS(20007) 同租户重复编码")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('admin')")
    public RoleResponse createRole(@Valid @RequestBody CreateRoleRequest request) {
        return RoleResponse.of(roleApplicationService.createRole(request.toCommand()));
    }

    @Operation(summary = "更新角色", description = "更新指定角色信息")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "更新成功")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "ROLE_SYSTEM_PROTECTED(20003)")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "ROLE_NOT_FOUND(20002)")
    @PutMapping("/{id}")
    @PreAuthorize("hasRole('admin')")
    public RoleResponse updateRole(@Parameter(description = "角色ID") @PathVariable Long id, @Valid @RequestBody UpdateRoleRequest request) {
        return RoleResponse.of(roleApplicationService.updateRole(id, request.toCommand()));
    }

    @Operation(summary = "删除角色", description = "删除指定角色")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "204", description = "删除成功")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "ROLE_SYSTEM_PROTECTED(20003)")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "ROLE_NOT_FOUND(20002)")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "ROLE_IN_USE(20020)")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('admin')")
    public void deleteRole(@Parameter(description = "角色ID") @PathVariable Long id) {
        roleApplicationService.deleteRole(id);
    }

    @Operation(summary = "查询角色详情", description = "根据 ID 获取角色详细信息")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "查询成功")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "ROLE_NOT_FOUND(20002)")
    @GetMapping("/{id}")
    public RoleResponse getRoleById(@Parameter(description = "角色ID") @PathVariable Long id) {
        return RoleResponse.of(roleApplicationService.getRoleById(id));
    }

    @Operation(summary = "查询角色列表", description = "分页查询所有角色")
    @GetMapping
    public Page<RoleResponse> listRoles(@ParameterObject
                                        @Parameter(description = "分页参数（page=页码从0开始, size=每页条数, sort=排序字段）")
                                        @PageableDefault Pageable pageable) {
        return roleApplicationService.listRoles(pageable).map(RoleResponse::of);
    }

    @Operation(summary = "条件查询角色", description = "按名称、标识、状态条件查询角色")
    @GetMapping("/query")
    @PreAuthorize("hasRole('admin')")
    public Page<RoleResponse> queryRoles(RoleQueryRequest request,
                                         @ParameterObject
                                         @Parameter(description = "分页参数（page=页码从0开始, size=每页条数, sort=排序字段）")
                                         @PageableDefault Pageable pageable) {
        return roleApplicationService.queryRoles(request.toQuery(), pageable).map(RoleResponse::of);
    }

    @Operation(summary = "查询拥有该角色的用户列表", description = "分页查询拥有指定角色的用户")
    @GetMapping("/{id}/users")
    @PreAuthorize("hasRole('admin')")
    public Page<UserResponse> getUsersByRole(@Parameter(description = "角色ID") @PathVariable Long id,
                                             @ParameterObject
                                             @Parameter(description = "分页参数（page=页码从0开始, size=每页条数, sort=排序字段）")
                                             @PageableDefault Pageable pageable) {
        return roleApplicationService.getUsersByRoleId(id, pageable).map(UserResponse::of);
    }

    @Operation(summary = "启用角色", description = "启用指定的角色")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "204", description = "启用成功")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "ROLE_NOT_FOUND(20002)")
    @PatchMapping("/{id}/enable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('admin')")
    public void enableRole(@Parameter(description = "角色ID") @PathVariable Long id) {
        roleApplicationService.enableRole(id);
    }

    @Operation(summary = "禁用角色", description = "禁用指定的角色")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "204", description = "禁用成功")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "ROLE_SYSTEM_PROTECTED(20003)")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "ROLE_NOT_FOUND(20002)")
    @PatchMapping("/{id}/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('admin')")
    public void disableRole(@Parameter(description = "角色ID") @PathVariable Long id) {
        roleApplicationService.disableRole(id);
    }


    @Operation(summary = "分页查询角色（稳定分页）", description = "返回 StablePage 结构的角色列表（0-based）")
    @GetMapping("/page")
    public StablePage<RoleResponse> page(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size, @RequestParam(defaultValue = "id,asc") String sort) {
        return StablePage.of(roleApplicationService.listRoles(
                StablePage.request(page, size, sort, java.util.Set.of("id", "roleName"))).map(RoleResponse::of));
    }
    public record ScopeRequest(@NotNull DataScope scope,
            @NotNull @Size(max = 100) java.util.Set<@NotNull @Positive Long> owners) {}

    @Operation(summary = "配置角色数据权限范围", description = "配置指定角色的数据范围（DataScope）及归属列表")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "配置成功")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "ROLE_NOT_FOUND(20002)")
    @PutMapping("/{id}/data-scope")
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public void configureScope(@PathVariable Long id, @Valid @RequestBody ScopeRequest request) {
        roleApplicationService.configureScope(id, request.scope(), request.owners());
    }
}
