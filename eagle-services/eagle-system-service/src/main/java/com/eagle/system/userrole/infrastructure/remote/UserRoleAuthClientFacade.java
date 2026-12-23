package com.eagle.system.userrole.infrastructure.remote;

import com.eagle.common.exception.NotFoundException;
import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 用户角色域对 {@code eagle-auth-service} 内部查询 API 的熔断降级门面。
 *
 * <p>集中通过 Spring Bean 的 {@code public} 方法触发 {@code @CircuitBreaker} AOP 代理，
 * 对“下游不可达 / 熔断开路”返回降级默认值，对编程错误原样上抛不掩盖故障。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserRoleAuthClientFacade {

    private static final int MAX_BATCH_SIZE = 100;

    private final AuthUserOnlineClient onlineUserClient;
    private final AuthAccountBlacklistClient blacklistClient;
    private final AuthAccountClient accountClient;

    /**
     * 反查指定账号当前在线 JTI 列表；下游不可达时降级为空列表。
     */
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "listJtisByAccountFallback")
    public List<String> listJtisByAccount(Long accountId) {
        return onlineUserClient.listJtisByAccount(accountId);
    }

    /**
     * 查询指定账号当前生效的黑名单记录；下游不可达时降级为 204 No Content。
     */
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "findBlacklistByAccountIdFallback")
    public ResponseEntity<AccountBlacklistSnapshot> findBlacklistByAccountId(Long accountId) {
        return blacklistClient.findByAccountId(accountId);
    }

    /**
     * 统计 auth 账号总数；下游不可达时降级返回 -1，由调用方切换本地兜底计数。
     */
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "countAccountsFallback")
    public long countAccounts() {
        return accountClient.count();
    }

    /**
     * 按分片（每批最多 100）批量查询账号快照；下游不可达时降级为空列表。
     */
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "findAccountsFallback")
    public List<AccountSnapshot> findAccounts(Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return List.of();
        }
        List<AccountSnapshot> result = new ArrayList<>();
        for (Set<Long> chunk : partitionAccountIds(accountIds)) {
            result.addAll(accountClient.findBatch(new AccountBatchRequest(chunk)));
        }
        return result;
    }

    /**
     * 按分片（每批最多 100）批量查询账号黑名单；下游不可达时降级为空列表。
     */
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "findBlacklistsByAccountIdsFallback")
    public List<AccountBlacklistSnapshot> findBlacklistsByAccountIds(Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return List.of();
        }
        List<AccountBlacklistSnapshot> result = new ArrayList<>();
        for (Set<Long> chunk : partitionAccountIds(accountIds)) {
            result.addAll(blacklistClient.findBatchByAccountIds(new AccountBatchRequest(chunk)));
        }
        return result;
    }

    /**
     * 按每批最多 100 个账号查询。租户查询不可用时显式失败，原单租户查询保留空集合降级。
     */
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "findOnlineAccountIdsFallback")
    public Set<Long> findOnlineAccountIds(@Nullable String tenant, Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> result = new LinkedHashSet<>();
        for (Set<Long> chunk : partitionAccountIds(accountIds)) {
            var batch = new AccountBatchRequest(chunk);
            if (tenant == null) {
                result.addAll(onlineUserClient.findOnlineAccountIds(batch));
            } else {
                try {
                    result.addAll(onlineUserClient.findTenantOnlineAccountIds(tenant, batch));
                } catch (NotFoundException ex) {
                    // 滚动升级窗口内旧版 Auth 尚未暴露租户在线批查端点，对外统一表现为依赖不可用而非 404。
                    throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(ex);
                }
            }
        }
        return result;
    }

    @SuppressWarnings("unused")
    private List<String> listJtisByAccountFallback(Long accountId, Throwable ex) {
        if (!isFallbackEligible(ex)) {
            sneakyThrow(ex);
        }
        log.warn("listJtisByAccount 降级为空列表: accountId={}", accountId, ex);
        return List.of();
    }

    @SuppressWarnings("unused")
    private ResponseEntity<AccountBlacklistSnapshot> findBlacklistByAccountIdFallback(
            Long accountId, Throwable ex) {
        if (!isFallbackEligible(ex)) {
            sneakyThrow(ex);
        }
        log.warn("findBlacklistByAccountId 降级为非黑名单: accountId={}", accountId, ex);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @SuppressWarnings("unused")
    private long countAccountsFallback(Throwable ex) {
        if (!isFallbackEligible(ex)) {
            sneakyThrow(ex);
        }
        log.warn("countAccounts 降级为 -1(可能熔断开路或下游故障)", ex);
        return -1L;
    }

    @SuppressWarnings("unused")
    private List<AccountSnapshot> findAccountsFallback(Set<Long> accountIds, Throwable ex) {
        if (!isFallbackEligible(ex)) {
            sneakyThrow(ex);
        }
        log.warn("findAccounts 降级为空列表: accountCount={}", accountIds.size(), ex);
        return List.of();
    }

    @SuppressWarnings("unused")
    private List<AccountBlacklistSnapshot> findBlacklistsByAccountIdsFallback(Set<Long> accountIds, Throwable ex) {
        if (!isFallbackEligible(ex)) {
            sneakyThrow(ex);
        }
        log.warn("findBlacklistsByAccountIds 降级为空列表: accountCount={}", accountIds.size(), ex);
        return List.of();
    }

    @SuppressWarnings("unused")
    private Set<Long> findOnlineAccountIdsFallback(@Nullable String tenant, Set<Long> accountIds, Throwable ex) {
        if (!isFallbackEligible(ex)) {
            sneakyThrow(ex);
        }
        if (tenant != null) {
            throw com.eagle.common.exception.codes.CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(ex);
        }
        log.warn("findOnlineAccountIds 降级为空集合: accountCount={}", accountIds.size(), ex);
        return Set.of();
    }

    private static List<Set<Long>> partitionAccountIds(Set<Long> accountIds) {
        List<Long> ordered = new ArrayList<>(accountIds);
        List<Set<Long>> chunks = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i += MAX_BATCH_SIZE) {
            int end = Math.min(i + MAX_BATCH_SIZE, ordered.size());
            chunks.add(new LinkedHashSet<>(ordered.subList(i, end)));
        }
        return chunks;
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
