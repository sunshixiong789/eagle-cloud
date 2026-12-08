package com.eagle.system.userrole.interfaces.controller.internal;

import com.eagle.system.userrole.application.service.AuthorizationQueryApplicationService;
import com.eagle.system.userrole.interfaces.dto.response.AuthorizationView;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 授权信息相关的内部 API(仅供 auth-service 通过服务发现调用,
 * 用于构建 JWT claims 中的用户姓名、角色码及当前租户上下文)。
 *
 * <p>由本服务校验调用方机器令牌及接口所需的 OAuth2 scope。
 */
@RestController
@RequestMapping("/internal/authorization")
@RequiredArgsConstructor
public class AuthorizationInternalController {

    private final AuthorizationQueryApplicationService authorizationQueryApplicationService;

    /**
     * 按 accountId 及可选目标 tenantId 查询授权信息。
     *
     * @param accountId 认证账号 ID
     * @param tenantId  可选目标租户编码
     * @return 用户存在返回 200 + AuthorizationView;不存在返回 404 Not Found
     */
    @GetMapping("/{accountId}")
    public ResponseEntity<AuthorizationView> findByAccountId(
            @PathVariable Long accountId,
            @RequestParam(value = "tenantId", required = false) @Nullable String tenantId) {
        return authorizationQueryApplicationService.findByAccountId(accountId, tenantId)
                .map(AuthorizationView::of)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
