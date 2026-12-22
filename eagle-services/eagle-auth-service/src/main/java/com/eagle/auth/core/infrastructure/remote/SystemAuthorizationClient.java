package com.eagle.auth.core.infrastructure.remote;

import com.eagle.auth.core.infrastructure.remote.dto.AuthorizationInfoDto;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * 授权信息内部 API 客户端(调 eagle-system-service {@code GET /internal/authorization/{accountId}})。
 *
 * <p><strong>返回语义</strong>:
 * <ul>
 *   <li>200 OK + body — 正常返回 {@link AuthorizationInfoDto}</li>
 *   <li>404 Not Found — system-service 找不到对应 User,starter 的 {@code EagleResponseErrorHandler}
 *       会抛 {@code NotFoundException},调用方应捕获并视为"账号无关联 user"</li>
 *   <li>403 Forbidden — 租户不可用或非活跃成员,抛 {@code ForbiddenException},不得降级读缓存</li>
 *   <li>其他状态码/网络异常 — 抛 {@code ServiceException}/{@code RuntimeException},
 *       调用方按熔断/缓存策略降级</li>
 * </ul>
 */
@HttpExchange("/internal/authorization")
public interface SystemAuthorizationClient {

    /**
     * 按 accountId 查询授权信息（无显式租户参数）。
     *
     * @param accountId 认证账号 ID
     * @return 授权信息 DTO
     */
    default AuthorizationInfoDto findByAccountId(Long accountId) {
        return findByAccountId(accountId, null);
    }

    /**
     * 按 accountId 与可选目标 tenantId 查询授权信息。
     *
     * @param accountId 认证账号 ID
     * @param tenantId  可选目标租户编码
     * @return 授权信息 DTO
     */
    @GetExchange("/{accountId}")
    AuthorizationInfoDto findByAccountId(
            @PathVariable Long accountId,
            @RequestParam(value = "tenantId", required = false) @Nullable String tenantId);
    /**
     * 根据上次确认的选择解析默认授权，失效成员回退至其他可用成员。
     * @param accountId 账号 ID
     * @param preferred 最近成功切换的租户，仅作为排序提示
     * @return 权威授权结果，查询失败时禁止以缓存授予权限
     */
    @GetExchange("/{accountId}")
    AuthorizationInfoDto findPreferred(@PathVariable Long accountId, @RequestParam("preferredTenantId") String preferred);
}
