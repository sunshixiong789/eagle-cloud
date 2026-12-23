package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.infrastructure.remote.SystemAuthorizationClient;
import com.eagle.auth.core.infrastructure.remote.dto.AuthorizationInfoDto;
import com.eagle.common.exception.NotFoundException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 仅包裹对 {@code eagle-system-service} 的远程授权 HTTP 查询，
 * 将 Auth 本地选租查询与 Redis 缓存操作隔离在断路器与重试边界之外。
 */
@Component
@ConditionalOnProperty(prefix = "eagle.authorization.system", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
class RemoteAuthorizationClientInvoker {

    private final SystemAuthorizationClient systemAuthorizationClient;

    @Retry(name = "eagle-default")
    @CircuitBreaker(name = "eagle-default")
    Optional<AuthorizationInfoDto> fetch(Long accountId, @Nullable String tenantId, @Nullable String preferred) {
        try {
            AuthorizationInfoDto dto;
            if (tenantId == null) {
                dto = preferred == null ? systemAuthorizationClient.findByAccountId(accountId)
                        : systemAuthorizationClient.findPreferred(accountId, preferred);
            } else {
                dto = systemAuthorizationClient.findByAccountId(accountId, tenantId);
            }
            return Optional.of(dto);
        } catch (NotFoundException ex) {
            return Optional.empty();
        }
    }
}
