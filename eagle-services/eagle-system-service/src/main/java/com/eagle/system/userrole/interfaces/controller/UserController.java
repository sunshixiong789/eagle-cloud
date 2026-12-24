package com.eagle.system.userrole.interfaces.controller;

import com.eagle.common.dto.EagleUser;
import com.eagle.system.userrole.application.service.UserApplicationService;
import com.eagle.system.userrole.interfaces.dto.request.AssignRolesRequest;
import com.eagle.system.userrole.interfaces.dto.request.UpdateProfileRequest;
import com.eagle.system.userrole.interfaces.dto.request.UpdateUserRequest;
import com.eagle.system.userrole.interfaces.dto.request.UserQueryRequest;
import com.eagle.system.userrole.interfaces.dto.response.AssignedRoleResponse;
import com.eagle.system.userrole.interfaces.dto.response.UserResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户管理控制器
 * <p>
 * 管理用户档案和角色分配。
 * 部门/岗位管理已下线;认证凭据操作由 auth 域的 AccountController 处理。
 *
 * @author sunshixiong
 */
@Tag(name = "用户管理", description = "用户档案和角色分配管理")
@RestController
@RequestMapping("users")
@RequiredArgsConstructor
@Validated
public class UserController {

    private final UserApplicationService userApplicationService;

    /**
     * 查询当前登录用户详情
     * <p>当前用户由 token 中的 accountId 解析，前端无需传 ID。filter chain 已强制登录。
     */
    @Operation(summary = "查询当前用户详情", description = "返回当前登录用户的档案信息",
            responses = {
                    @ApiResponse(responseCode = "200", description = "查询成功"),
                    @ApiResponse(responseCode = "404", description = "USER_NOT_FOUND(10001)")
            })
    @GetMapping("/me")
    public UserResponse getCurrentUser(@AuthenticationPrincipal @Nullable EagleUser principal) {
        return UserResponse.of(userApplicationService.getCurrentUserByAccountId(requireAccountId(principal)));
    }

    /**
     * 更新当前登录用户档案
     */
    @Operation(summary = "更新当前用户档案", description = "更新当前登录用户的基本信息",
            responses = {
                    @ApiResponse(responseCode = "200", description = "更新成功"),
                    @ApiResponse(responseCode = "404", description = "USER_NOT_FOUND(10001)")
            })
    @PutMapping("/me")
    public UserResponse updateCurrentUser(@AuthenticationPrincipal @Nullable EagleUser principal,
                                          @Valid @RequestBody UpdateProfileRequest request) {
        return UserResponse.of(
                userApplicationService.updateCurrentUserByAccountId(requireAccountId(principal), request.toCommand()));
    }

    private Long requireAccountId(@Nullable EagleUser principal) {
        Long accountId = principal != null ? principal.getId() : null;
        if (accountId == null) {
            throw new AuthenticationCredentialsNotFoundException("未登录或缺少用户身份信息");
        }
        return accountId;
    }

    /**
     * 更新用户档案信息
     */
    @Operation(summary = "更新用户档案", description = "更新用户基本信息",
            responses = {
                    @ApiResponse(responseCode = "200", description = "更新成功"),
                    @ApiResponse(responseCode = "404", description = "USER_NOT_FOUND(10001)")
            })
    @PutMapping("/{id}")
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public UserResponse updateUser(@Parameter(description = "用户ID") @PathVariable Long id,
                                   @Valid @RequestBody UpdateUserRequest request) {
        return UserResponse.of(userApplicationService.updateUser(id, request.toCommand()));
    }

    /**
     * 根据 ID 查询用户详情
     */
    @Operation(summary = "查询用户详情", description = "根据 ID 获取用户详细信息",
            responses = {
                    @ApiResponse(responseCode = "200", description = "查询成功"),
                    @ApiResponse(responseCode = "404", description = "USER_NOT_FOUND(10001)")
            })
    @GetMapping("/{id}")
    @PreAuthorize("hasRole('admin')")
    public UserResponse getUserById(@Parameter(description = "用户ID") @PathVariable Long id) {
        return UserResponse.of(userApplicationService.getUserById(id));
    }

    /**
     * 分页查询用户列表
     */
    @Operation(summary = "查询用户列表", description = "分页查询所有用户")
    @GetMapping
    @PreAuthorize("hasRole('admin')")
    public Page<UserResponse> queryUsers(@ParameterObject
                                         @Parameter(description = "分页参数（page=页码从0开始, size=每页条数, sort=排序字段）")
                                         @PageableDefault Pageable pageable) {
        return userApplicationService.queryUsers(pageable).map(UserResponse::of);
    }

    /**
     * 条件查询用户
     *
     * @param request  查询条件
     * @param pageable 分页参数
     * @return 用户分页响应
     */
    @Operation(summary = "条件查询用户", description = "根据条件分页查询用户")
    @GetMapping("/query")
    @PreAuthorize("hasRole('admin')")
    public Page<UserResponse> queryUsers(UserQueryRequest request,
                                         @ParameterObject
                                         @Parameter(description = "分页参数（page=页码从0开始, size=每页条数, sort=排序字段）")
                                         @PageableDefault Pageable pageable) {
        return userApplicationService.queryUsers(request.toQuery(), pageable).map(UserResponse::of);
    }

    /**
     * 分配角色
     *
     * @param id      用户 ID
     * @param request 分配角色请求
     */
    @Operation(summary = "分配角色", description = "为用户分配角色",
            responses = {
                    @ApiResponse(responseCode = "204", description = "分配成功"),
                    @ApiResponse(responseCode = "400", description = "MAX_ROLES_EXCEEDED(10013) / ADMIN_USER_PROTECTED(10014)"),
                    @ApiResponse(responseCode = "403", description = "TENANT_CONTEXT_MISSING(17003) / TENANT_ROLE_SCOPE_MISMATCH(41013)"),
                    @ApiResponse(responseCode = "404", description = "USER_NOT_FOUND(10001)")
            })
    @PatchMapping("/{id}/roles")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('admin')")
    public void assignRoles(@Parameter(description = "用户ID") @PathVariable Long id,
                            @Valid @RequestBody AssignRolesRequest request) {
        userApplicationService.assignRoles(id, request.roleIds());
    }

    /**
     * 获取用户已分配角色列表
     *
     * @param id 用户 ID
     * @return 已分配角色列表
     */
    @Operation(summary = "获取用户已分配角色",
            responses = {
                    @ApiResponse(responseCode = "200", description = "查询成功"),
                    @ApiResponse(responseCode = "404", description = "USER_NOT_FOUND(10001)")
            })
    @GetMapping("/{id}/roles")
    @PreAuthorize("hasRole('admin')")
    public List<AssignedRoleResponse> getUserRoles(@Parameter(description = "用户ID") @PathVariable Long id) {
        return userApplicationService.getUserRoles(id).stream()
                .map(AssignedRoleResponse::of)
                .toList();
    }

}
