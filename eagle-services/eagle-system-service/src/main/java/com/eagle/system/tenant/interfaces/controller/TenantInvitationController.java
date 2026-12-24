package com.eagle.system.tenant.interfaces.controller;

import com.eagle.common.dto.EagleUser;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.application.service.TenantInvitationApplicationService;
import com.eagle.system.tenant.interfaces.dto.response.TenantMemberResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "租户邀请", description = "租户邀请签发、接受与撤销")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/tenant/invitations")
public class TenantInvitationController {
    private final TenantInvitationApplicationService invitations;

    public record Issue(@NotNull Long roleId) {}

    public record Accept(@NotNull @Pattern(regexp = "[0-9a-f]{64}") String token) {
        @Override
        public String toString() {
            return "Accept[redacted]";
        }
    }

    @Operation(summary = "签发租户邀请", description = "为当前租户签发指定角色的一次性邀请令牌",
            responses = {
                    @ApiResponse(responseCode = "201", description = "签发成功"),
                    @ApiResponse(responseCode = "403", description = "TENANT_CONTEXT_MISSING(17003) / TENANT_ROLE_SCOPE_MISMATCH(41013)"),
                    @ApiResponse(responseCode = "404", description = "TENANT_NOT_FOUND(41001)")
            })
    @PostMapping
    @PreAuthorize("hasRole('admin')")
    public ResponseEntity<TenantInvitationApplicationService.Issued> issue(@RequestBody @Valid Issue request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(invitations.issue(currentTenant(), request.roleId()));
    }

    @Operation(summary = "撤销租户邀请", description = "撤销当前租户下尚未使用的邀请",
            responses = {
                    @ApiResponse(responseCode = "204", description = "撤销成功"),
                    @ApiResponse(responseCode = "400", description = "INVITATION_UNAVAILABLE(41015)"),
                    @ApiResponse(responseCode = "403", description = "TENANT_CONTEXT_MISSING(17003)")
            })
    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('admin')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@Parameter(description = "邀请 ID") @PathVariable Long id) {
        invitations.revoke(currentTenant(), id);
    }

    @Operation(summary = "接受租户邀请", description = "使用邀请令牌将当前账号加入目标租户并授予预设角色",
            responses = {
                    @ApiResponse(responseCode = "200", description = "接受成功"),
                    @ApiResponse(responseCode = "400", description = "INVITATION_UNAVAILABLE(41015) / TENANT_MEMBER_LIMIT_EXCEEDED(41011)"),
                    @ApiResponse(responseCode = "404", description = "TENANT_NOT_FOUND(41001)"),
                    @ApiResponse(responseCode = "409", description = "TENANT_MEMBER_ALREADY_EXISTS(41008)")
            })
    @PostMapping("/accept")
    public TenantMemberResponse accept(@RequestBody @Valid Accept request,
            @AuthenticationPrincipal @Nullable EagleUser principal) {
        if (principal == null || principal.getId() == null) {
            throw new AuthenticationCredentialsNotFoundException("缺少账号身份");
        }
        return TenantMemberResponse.of(invitations.accept(request.token(), principal.getId()));
    }

    private static String currentTenant() {
        if (!TenantRuntime.isEnabled()) {
            return TenantRuntime.getDefaultTenantId();
        }
        String id = TenantContextHolder.getTenantId();
        if (id == null || id.isBlank()) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }
        return id;
    }
}
