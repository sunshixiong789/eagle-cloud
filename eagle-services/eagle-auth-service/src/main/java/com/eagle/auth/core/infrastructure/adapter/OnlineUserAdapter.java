package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.common.exception.codes.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * {@link OnlineUserPort} 的 Redis 实现。
 *
 * <p>Redis Key 规范：
 * <ul>
 *   <li>{@code online:users:{jti}}        — OnlineUserInfo JSON，TTL = token 有效期</li>
 *   <li>{@code account:online:{accountId}} — Set&lt;jti&gt; 反向索引，TTL = token 有效期</li>
 *   <li>{@code token:blacklist:{jti}}     — "1"，TTL = token 剩余有效期</li>
 * </ul>
 *
 * @author sunshixiong
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OnlineUserAdapter implements OnlineUserPort {

    private static final String ONLINE_KEY_PREFIX = "online:users:";
    private static final String ACCOUNT_INDEX_PREFIX = "account:online:";
    private static final String BLACKLIST_KEY_PREFIX = "token:blacklist:";
    private static final long DEFAULT_TTL_SECONDS = 3600L;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final org.springframework.jdbc.core.JdbcOperations jdbc;

    @Override
    public void trackLogin(OnlineUserInfo info) {
        try {
            String json = objectMapper.writeValueAsString(info);
            Duration ttl = Duration.ofSeconds(info.expiresIn());
            redisTemplate.opsForValue().set(ONLINE_KEY_PREFIX + info.tokenId(), json, ttl);
            if (info.userId() != null) {
                String indexKey = ACCOUNT_INDEX_PREFIX + info.userId();
                redisTemplate.opsForSet().add(indexKey, info.tokenId());
                redisTemplate.expire(indexKey, ttl);
            }
        } catch (Exception e) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(e);
        }
    }

    @Override
    public List<OnlineUserInfo> listOnlineUsers() {
        List<OnlineUserInfo> result = new ArrayList<>();
        try (var cursor = redisTemplate.scan(ScanOptions.scanOptions()
                .match(ONLINE_KEY_PREFIX + "*").count(100).build())) {
            cursor.forEachRemaining(key -> {
                String json = redisTemplate.opsForValue().get(key);
                if (json != null) {
                    try {
                        result.add(objectMapper.readValue(json, OnlineUserInfo.class));
                    } catch (Exception e) {
                        log.warn("Skipping malformed OnlineUserInfo for key: {}", key, e);
                    }
                }
            });
        } catch (Exception e) {
            log.warn("failed to list online users from redis, returning empty list", e);
        }
        return result;
    }

    @Override
    public List<String> listJtisByAccount(Long accountId) {
        if (accountId == null) {
            return List.of();
        }
        try {
            Set<String> jtis = redisTemplate.opsForSet().members(ACCOUNT_INDEX_PREFIX + accountId);
            return jtis == null ? List.of() : new ArrayList<>(jtis);
        } catch (Exception e) {
            log.warn("failed to list jtis by accountId={}", accountId, e);
            return List.of();
        }
    }

    @Override
    public Set<Long> findOnlineAccountIds(Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> onlineAccountIds = new LinkedHashSet<>();
        try {
            var setOps = redisTemplate.opsForSet();
            for (Long accountId : accountIds) {
                if (accountId == null) {
                    continue;
                }
                Long count = setOps.size(ACCOUNT_INDEX_PREFIX + accountId);
                if (count != null && count > 0) {
                    onlineAccountIds.add(accountId);
                }
            }
        } catch (Exception e) {
            log.warn("failed to batch check online accounts, returning collected size={}",
                    onlineAccountIds.size(), e);
        }
        return onlineAccountIds;
    }

    @Override
    public void forceLogout(String tokenId) {
        try {
            String onlineKey = ONLINE_KEY_PREFIX + tokenId;
            Long ttl = redisTemplate.getExpire(onlineKey, TimeUnit.MILLISECONDS);
            String json = redisTemplate.opsForValue().get(onlineKey);

            // 先确认撤销，再清理索引和在线记录。重试不能缩短已有撤销的有效期。
            Duration remaining = ttl != null && ttl > 0
                    ? Duration.ofMillis(ttl) : Duration.ofSeconds(DEFAULT_TTL_SECONDS);
            Boolean created = redisTemplate.opsForValue().setIfAbsent(BLACKLIST_KEY_PREFIX + tokenId, "1", remaining);
            if (created == null) {
                throw new IllegalStateException("Redis 未确认会话撤销");
            }
            // 黑名单只覆盖访问令牌的剩余寿命，强退还需令持久化的刷新凭据失效。
            jdbc.update("DELETE FROM oauth2_authorization WHERE eagle_access_jti = ?", tokenId);
            if (json != null) {
                try {
                    OnlineUserInfo info = objectMapper.readValue(json, OnlineUserInfo.class);
                    if (info.userId() != null) {
                        redisTemplate.opsForSet().remove(ACCOUNT_INDEX_PREFIX + info.userId(), tokenId);
                    }
                } catch (JacksonException ex) {
                    log.warn("会话已撤销，在线记录格式异常，账号索引等待过期");
                }
            }
            redisTemplate.delete(onlineKey);
        } catch (RuntimeException ex) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(ex);
        }
    }

    @Override
    public boolean isBlacklisted(String jti) {
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(BLACKLIST_KEY_PREFIX + jti));
        } catch (Exception e) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(e);
        }
    }
}
