package com.eagle.auth.core.interfaces.controller;

import com.eagle.common.dto.EagleUser;
import com.eagle.auth.core.application.command.FreezeAccountCommand;
import com.eagle.auth.core.application.service.AccountDeletionApplicationService;
import com.eagle.auth.core.application.service.AccountApplicationService;
import com.eagle.auth.core.interfaces.dto.request.BindPhoneRequest;
import com.eagle.auth.core.interfaces.dto.request.ChangePasswordRequest;
import com.eagle.auth.core.interfaces.dto.request.ChangePhoneRequest;
import com.eagle.auth.core.interfaces.dto.request.CreateAccountRequest;
import com.eagle.auth.core.interfaces.dto.request.FreezeAccountRequest;
import com.eagle.auth.core.interfaces.dto.request.RegisterAccountRequest;
import com.eagle.auth.core.interfaces.dto.request.ResetPasswordRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 账号管理控制器
 * <p>
 * 所有认证凭据相关操作（注册、密码、锁定、删除）归属 auth 域。
 *
 * @author sunshixiong
 */
@Tag(name = "账号管理", description = "账号认证凭据相关操作（注册、密码、锁定、删除）")
@RestController
@RequestMapping("/accounts")
@RequiredArgsConstructor
public class AccountController {

    private final AccountApplicationService accountApplicationService;
    private final AccountDeletionApplicationService accountDeletionApplicationService;

    @Operation(summary = "用户自主注册",
            responses = {
                    @ApiResponse(responseCode = "201", description = "注册成功"),
                    @ApiResponse(responseCode = "400", description = "INVALID_PHONE_FORMAT(12005)"),
                    @ApiResponse(responseCode = "409", description = "ACCOUNT_ALREADY_EXISTS(11023) / PHONE_ALREADY_BOUND(11031)")
            })
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirements
    public Map<String, Long> register(@Valid @RequestBody RegisterAccountRequest request) {
        Long accountId = accountApplicationService.register(
                request.username(), request.password(), request.phone(),
                request.email(), request.nickname());
        return Map.of("accountId", accountId);
    }

    @Operation(summary = "管理员创建账号",
            responses = {
                    @ApiResponse(responseCode = "201", description = "创建成功"),
                    @ApiResponse(responseCode = "409", description = "ACCOUNT_ALREADY_EXISTS(11023) / PHONE_ALREADY_BOUND(11031)")
            })
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public Map<String, Long> createAccount(@Valid @RequestBody CreateAccountRequest request) {
        Long accountId = accountApplicationService.createAccount(
                request.username(), request.password(), request.phone(),
                request.nickname(), request.name(), request.email());
        return Map.of("accountId", accountId);
    }

    @Operation(summary = "短信验证码重置密码",
            responses = {
                    @ApiResponse(responseCode = "204", description = "重置成功"),
                    @ApiResponse(responseCode = "400", description = "SMS_CODE_INVALID(11032) / ACCOUNT_FROZEN(11038)"),
                    @ApiResponse(responseCode = "404", description = "PHONE_NOT_BOUND(11030)")
            })
    @PostMapping("/password/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SecurityRequirements
    public void resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        accountApplicationService.resetPasswordByPhone(
                request.phone(), request.code(), request.newPassword());
    }

    @Operation(summary = "绑定手机号",
            description = "验证手机号后绑定到当前账号，手机号已被其他账号使用时返回冲突",
            responses = {
                    @ApiResponse(responseCode = "200", description = "绑定成功"),
                    @ApiResponse(responseCode = "400", description = "SMS_CODE_INVALID(11032) / ACCOUNT_FROZEN(11038) / ACCOUNT_PHONE_ALREADY_SET(11033)"),
                    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND(11022)"),
                    @ApiResponse(responseCode = "409", description = "PHONE_ALREADY_BOUND(11031)")
            })
    @PostMapping("/{accountId}/phone")
    @PreAuthorize("#accountId == authentication.principal.id")
    public Map<String, Boolean> bindPhone(
            @Parameter(description = "账号ID") @PathVariable Long accountId,
            @Valid @RequestBody BindPhoneRequest request) {
        accountApplicationService.bindPhone(accountId, request.phone(), request.code());
        // 旧客户端仍读取 merged 字段。
        return Map.of("merged", false);
    }

    @Operation(summary = "修改手机号",
            responses = {
                    @ApiResponse(responseCode = "204", description = "修改成功"),
                    @ApiResponse(responseCode = "400", description = "SMS_CODE_INVALID(11032) / PHONE_NOT_CHANGED(11050)"),
                    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND(11022)"),
                    @ApiResponse(responseCode = "409", description = "PHONE_ALREADY_BOUND(11031)")
            })
    @PutMapping("/{accountId}/phone")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("#accountId == authentication.principal.id")
    public void changePhone(@Parameter(description = "账号ID") @PathVariable Long accountId,
                            @Valid @RequestBody ChangePhoneRequest request) {
        accountApplicationService.changePhone(accountId, request.phone(), request.code());
    }

    @Operation(summary = "修改密码",
            responses = {
                    @ApiResponse(responseCode = "204", description = "修改成功"),
                    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND(11022)")
            })
    @PutMapping("/{accountId}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("#accountId == authentication.principal.id")
    public void changePassword(@Parameter(description = "账号ID") @PathVariable Long accountId,
                               @Valid @RequestBody ChangePasswordRequest request) {
        accountApplicationService.changePassword(accountId, request.newPassword());
    }

    @Operation(summary = "冻结账号",
            responses = {
                    @ApiResponse(responseCode = "204", description = "冻结成功"),
                    @ApiResponse(responseCode = "400", description = "ADMIN_ACCOUNT_PROTECTED(11045) / ACCOUNT_FREEZE_UNTIL_INVALID(11040)"),
                    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND(11022)")
            })
    @PatchMapping("/{accountId}/freeze")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public void freezeAccount(@Parameter(description = "账号ID") @PathVariable Long accountId,
                              @Valid @RequestBody FreezeAccountRequest request,
                              @AuthenticationPrincipal @Nullable EagleUser principal) {
        String operatorName = principal != null && principal.getName() != null ? principal.getName() : "admin";
        accountApplicationService.freezeAccount(accountId,
                new FreezeAccountCommand(request.reason(), request.freezeUntil(),
                        request.remark(),
                        principal != null ? principal.getId() : null,
                        operatorName));
    }

    @Operation(summary = "解冻账号",
            responses = {
                    @ApiResponse(responseCode = "204", description = "解冻成功"),
                    @ApiResponse(responseCode = "400", description = "ACCOUNT_NOT_FROZEN(11039)"),
                    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND(11022)")
            })
    @PatchMapping("/{accountId}/unfreeze")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin()")
    public void unfreezeAccount(@Parameter(description = "账号ID") @PathVariable Long accountId,
                                @AuthenticationPrincipal @Nullable EagleUser principal) {
        String operatorName = principal != null && principal.getName() != null ? principal.getName() : "admin";
        accountApplicationService.unfreezeAccount(accountId,
                principal != null ? principal.getId() : null,
                operatorName);
    }

    @Operation(summary = "删除账号",
            responses = {
                    @ApiResponse(responseCode = "204", description = "删除成功"),
                    @ApiResponse(responseCode = "400", description = "ADMIN_ACCOUNT_PROTECTED(11045)"),
                    @ApiResponse(responseCode = "404", description = "ACCOUNT_NOT_FOUND(11022)")
            })
    @DeleteMapping("/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@eagleAuthz.isPlatformAdmin() or #accountId == authentication.principal.id")
    public void deleteAccount(@Parameter(description = "账号ID") @PathVariable Long accountId) {
        accountDeletionApplicationService.deleteAccount(accountId);
    }
}
