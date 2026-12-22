package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.common.exception.codes.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.util.CacheLoadBudget;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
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

    private static final List<String> INDEX = List.of(OnlineIndexScripts.EPOCH, OnlineIndexScripts.READY);
    private static final List<String> BUILD = List.of(OnlineIndexScripts.EPOCH, OnlineIndexScripts.READY,
            OnlineIndexScripts.LEASE);
    private static final DateTimeFormatter ORDER = DateTimeFormatter.ofPattern("uuuuMMddHHmmssSSSSSSSSS");
    private final CacheLoadBudget reads = new CacheLoadBudget(4);

    @Override
    public void trackLogin(OnlineUserInfo info) {
        try {
            update("login", info, objectMapper.writeValueAsString(info), "");
        } catch (RuntimeException failure) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(failure);
        }
    }

    private static String scope(@Nullable String tenant) {
        return tenant == null ? "global" : "tenant:" + TenantIdValidator.validate(tenant);
    }

    private void update(String action, OnlineUserInfo info, String body, String owner) {
        String id = info.userId() != null ? "u:" + info.userId() : "n:" + info.username();
        String token = info.tokenId();
        var keys = List.of(OnlineIndexScripts.EPOCH, ONLINE_KEY_PREFIX + token, BLACKLIST_KEY_PREFIX + token,
                ACCOUNT_INDEX_PREFIX + info.userId(), OnlineIndexScripts.LEASE);
        Long changed = redisTemplate.execute(OnlineIndexScripts.UPDATE, keys, action, scope(info.tenantId()), id,
                token, ORDER.format(info.loginTime()) + "|" + token, body, Long.toString(info.expiresIn()), owner);
        if (!Long.valueOf(1).equals(changed)) {
            throw new IllegalStateException("在线会话索引未确认");
        }
    }

    // 固定频率调度到虚拟线程，重建独占租约跨实例生效。只在缺少就绪标记时扫描。
    @Scheduled(fixedRate = 30000)
    public void rebuildIfNeeded() {
        String owner = UUID.randomUUID().toString();
        if (!Long.valueOf(1).equals(redisTemplate.execute(OnlineIndexScripts.BEGIN, BUILD, owner))) {
            return;
        }
        try (var cursor = redisTemplate.scan(ScanOptions.scanOptions().match(ONLINE_KEY_PREFIX + "*").count(100).build())) {
            while (cursor.hasNext()) {
                String key = cursor.next();
                String body = redisTemplate.opsForValue().get(key);
                if (body != null) {
                    var info = objectMapper.readValue(body, OnlineUserInfo.class);
                    if (!key.equals(ONLINE_KEY_PREFIX + info.tokenId())) {
                        throw new IllegalStateException("会话来源不一致");
                    }
                    update("restore", info, body, owner);
                }
            }
        } catch (RuntimeException failure) {
            // 不输出含会话原文的解析异常。租约超时后另起新代，失败代不会对外提供统计。
            log.error("在线索引重建中断，等待重试，原因={}", failure.getClass().getSimpleName());
            return;
        }
        if (!Long.valueOf(1).equals(redisTemplate.execute(OnlineIndexScripts.FINISH, BUILD, owner))) {
            throw new IllegalStateException("在线会话重建租约已失效");
        }
    }

    @Override
    public Page page(@Nullable String tenant, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        String group = scope(tenant);
        return query(() -> {
            String raw = Objects.requireNonNull(redisTemplate.execute(OnlineIndexScripts.PAGE, INDEX, group,
                    Long.toString((long) page * size), Integer.toString(size)));
            String[] values = objectMapper.readValue(raw, String[].class);
            int total = Integer.parseInt(values[0]);
            if (total < 0 || values.length - 1 != Math.clamp(total - (long) page * size, 0, size)) {
                throw new IllegalStateException("在线用户页数据不完整");
            }
            List<OnlineUserInfo> result = new ArrayList<>();
            for (int i = 1; i < values.length; i++) {
                var info = objectMapper.readValue(values[i], OnlineUserInfo.class);
                if (tenant != null && !tenant.equals(info.tenantId())) {
                    throw new IllegalStateException("在线用户索引不一致");
                }
                result.add(info);
            }
            return new Page(total, result);
        });
    }

    @Override
    public long count(@Nullable String tenant) {
        String group = scope(tenant);
        return query(() -> Objects.requireNonNull(redisTemplate.execute(OnlineIndexScripts.COUNT, INDEX, group)));
    }

    @Override
    public boolean belongsTo(String tenant, String tokenId) {
        return query(() -> {
            String raw = redisTemplate.opsForValue().get(ONLINE_KEY_PREFIX + tokenId);
            if (raw == null) {
                return false;
            }
            OnlineUserInfo info = objectMapper.readValue(raw, OnlineUserInfo.class);
            return tokenId.equals(info.tokenId()) && tenant.equals(info.tenantId());
        });
    }

    private <T> T query(Supplier<T> loader) {
        return reads.load(() -> {
            try {
                return loader.get();
            } catch (RuntimeException ex) {
                throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(ex);
            }
        });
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
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(e);
        }
    }

    @Override
    public Set<Long> findOnlineAccountIds(@Nullable String tenant, Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return Set.of();
        }
        if (accountIds.size() > 100) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        return query(() -> {
            var args = new ArrayList<String>();
            args.add(scope(tenant));
            accountIds.stream().filter(Objects::nonNull).map(String::valueOf).forEach(args::add);
            String raw = Objects.requireNonNull(redisTemplate.execute(OnlineIndexScripts.ACCOUNTS, INDEX, args.toArray()));
            Set<Long> online = new LinkedHashSet<>();
            if (!raw.isEmpty()) {
                for (String value : raw.split(",")) {
                    online.add(Long.parseLong(value));
                }
            }
            return online;
        });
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
                update("logout", objectMapper.readValue(json, OnlineUserInfo.class), json, "");
            } else {
                redisTemplate.delete(onlineKey);
            }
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
