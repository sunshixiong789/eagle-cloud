package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.domain.port.AuthorizationInfo;
import com.eagle.auth.core.domain.port.AuthorizationPort;
import com.eagle.auth.core.infrastructure.remote.SystemAuthorizationClient;
import com.eagle.auth.core.infrastructure.remote.dto.AuthorizationInfoDto;
import com.eagle.auth.core.infrastructure.security.TenantSelectionStore;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.common.tenant.TenantRuntime;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

/**
 * {@link AuthorizationPort} 的远程实现:通过 RestClient 调 eagle-system-service
 * 的 {@code /internal/authorization/{accountId}} 内部端点,把姓名 + 角色码 + 租户上下文注入到 JWT claims。
 *
 * <p><strong>容错与多租户安全策略</strong>:
 * <ul>
 *   <li>仅兼容单租户的网络/下游不可达异常（{@link RestClientException} / {@link CallNotPermittedException}）走 Redis 缓存降级</li>
 *   <li>HTTP 403 ({@code ForbiddenException}) 必须原样传播，<strong>严禁</strong>降级命中缓存</li>
 *   <li>缓存键按租户分桶隔离：{@code eagle:auth:authorization:{accountId}} 或 {@code ...:{accountId}:t:{tenantId}}</li>
 * </ul>
 *
 * @author sunshixiong
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "eagle.authorization.system", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class RemoteAuthorizationAdapter implements AuthorizationPort {

    private static final String CACHE_KEY_PREFIX = "eagle:auth:authorization:";
    private static final Duration CACHE_TTL = Duration.ofHours(24);

    private final SystemAuthorizationClient systemAuthorizationClient;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final TenantSelectionStore selections;

    @Override
    @Retry(name = "eagle-default")
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "findFromCache")
    public Optional<AuthorizationInfo> findAuthorizationInfo(Long accountId) {
        return fetchAndCache(accountId, null);
    }

    @Override
    @Retry(name = "eagle-default")
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "findFromCache")
    public Optional<AuthorizationInfo> findAuthorizationInfo(Long accountId, @Nullable String tenantId) {
        return fetchAndCache(accountId, tenantId);
    }

    private Optional<AuthorizationInfo> fetchAndCache(Long accountId, @Nullable String tenantId) {
        AuthorizationInfoDto dto;
        try {
            if (tenantId == null) {
                String preferred = TenantRuntime.isEnabled() ? selections.preferred(accountId) : null;
                dto = preferred == null ? systemAuthorizationClient.findByAccountId(accountId)
                        : systemAuthorizationClient.findPreferred(accountId, preferred);
            } else {
                dto = systemAuthorizationClient.findByAccountId(accountId, tenantId);
            }
        } catch (NotFoundException ex) {
            try {
                redisTemplate.delete(cacheKey(accountId, tenantId));
            } catch (RuntimeException cacheEx) {
                log.warn("authorization cache eviction failed: accountId={}, tenantId={}",
                        accountId, tenantId, cacheEx);
            }
            log.debug("authorization not found, accountId={}, tenantId={}", accountId, tenantId);
            return Optional.empty();
        }
        cache(accountId, tenantId, dto);
        return Optional.of(toAuthorizationInfo(dto));
    }

    /**
     * 兼容无租户参数的降级回调入口。
     */
    @SuppressWarnings("unused")
    Optional<AuthorizationInfo> findFromCache(Long accountId, Throwable ex) {
        return findFromCache(accountId, null, ex);
    }

    /**
     * 多租户授权必须由权威源确认，禁止使用可能包含已撤销角色的快照签发新票据。
     * 403 ForbiddenException、编程错误等非不可达异常直接上抛，绝不读取缓存。
     */
    @SuppressWarnings("unused")
    Optional<AuthorizationInfo> findFromCache(Long accountId, @Nullable String tenantId, Throwable ex) {
        if (!isFallbackEligible(ex)) {
            sneakyThrow(ex);
        }
        if (TenantRuntime.isEnabled() || tenantId != null) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
        }
        Optional<AuthorizationInfo> cached = readCache(accountId, tenantId);
        if (cached.isPresent()) {
            log.warn("authorization remote unavailable, served from cache: accountId={}, tenantId={}, reason={}",
                    accountId, tenantId, ex.toString());
            return cached;
        }
        log.warn("authorization remote unavailable, no cache: accountId={}, tenantId={}, reason={}",
                accountId, tenantId, ex.toString());
        return Optional.empty();
    }

    private static AuthorizationInfo toAuthorizationInfo(AuthorizationInfoDto dto) {
        Set<String> roleCodes = dto.roleCodes() != null ? dto.roleCodes() : Set.of();
        return new AuthorizationInfo(dto.name(), dto.avatar(), roleCodes, dto.tenantId());
    }

    private void cache(Long accountId, @Nullable String tenantId, AuthorizationInfoDto dto) {
        try {
            String json = objectMapper.writeValueAsString(dto);
            redisTemplate.opsForValue().set(cacheKey(accountId, tenantId), json, CACHE_TTL);
        } catch (RuntimeException e) {
            log.warn("authorization cache write failed: accountId={}, tenantId={}", accountId, tenantId, e);
        }
    }

    private Optional<AuthorizationInfo> readCache(Long accountId, @Nullable String tenantId) {
        try {
            String json = redisTemplate.opsForValue().get(cacheKey(accountId, tenantId));
            if (json == null) {
                return Optional.empty();
            }
            AuthorizationInfoDto dto = objectMapper.readValue(json, AuthorizationInfoDto.class);
            return Optional.of(toAuthorizationInfo(dto));
        } catch (RuntimeException e) {
            log.warn("authorization cache read failed: accountId={}, tenantId={}", accountId, tenantId, e);
            return Optional.empty();
        }
    }

    private static String cacheKey(Long accountId, @Nullable String tenantId) {
        return tenantId == null
                ? CACHE_KEY_PREFIX + accountId
                : CACHE_KEY_PREFIX + accountId + ":t:" + tenantId;
    }

    private static boolean isFallbackEligible(Throwable ex) {
        return ex instanceof RestClientException
                || ex instanceof CallNotPermittedException;
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneakyThrow(Throwable ex) throws E {
        throw (E) ex;
    }
}
