package com.eagle.system.tenant.interfaces.controller;

import com.eagle.common.dto.EagleUser;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.application.service.TenantInvitationApplicationService;
import com.eagle.system.tenant.interfaces.dto.response.TenantMemberResponse;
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

    @PostMapping
    @PreAuthorize("hasRole('admin')")
    public ResponseEntity<TenantInvitationApplicationService.Issued> issue(@RequestBody @Valid Issue request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(invitations.issue(currentTenant(), request.roleId()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('admin')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable Long id) {
        invitations.revoke(currentTenant(), id);
    }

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
