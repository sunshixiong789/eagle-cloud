package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.common.exception.codes.CommonErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * {@link OnlineUserPort} 的空实现（当 Redis 不可用时的降级方案）。
 *
 * <p>当容器中不存在 {@link OnlineUserAdapter}（例如没有 Redis 连接）时生效。
 *
 * @author sunshixiong
 */
@Slf4j
@Component
@ConditionalOnMissingBean(OnlineUserAdapter.class)
public class NoOpOnlineUserAdapter implements OnlineUserPort {

    @Override
    public void trackLogin(OnlineUserInfo info) {
        log.debug("Online user tracking disabled (no Redis available), skipping trackLogin for tokenId: {}", info.tokenId());
    }

    @Override
    public Page page(@Nullable String tenant, int page, int size) {
        throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
    }

    @Override
    public long count(@Nullable String tenant) {
        throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
    }

    @Override
    public boolean belongsTo(String tenant, String tokenId) {
        throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
    }

    @Override
    public void forceLogout(String tokenId) {
        throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
    }

    @Override
    public boolean isBlacklisted(String jti) {
        log.debug("Online user tracking disabled (no Redis available), defaulting isBlacklisted to false for jti: {}", jti);
        return false;
    }

    @Override
    public List<String> listJtisByAccount(Long accountId) {
        log.debug("Online user tracking disabled (no Redis available), returning empty jtis for accountId: {}", accountId);
        return List.of();
    }

    @Override
    public Set<Long> findOnlineAccountIds(@Nullable String tenant, Set<Long> accountIds) {
        log.debug("Online user tracking disabled (no Redis available), returning empty online accounts");
        return Set.of();
    }
}
