package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.common.exception.codes.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.util.CacheLoadBudget;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import tools.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.concurrent.atomic.AtomicLong;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Arrays;

/**
 * {@link OnlineUserPort} 的 Redis 实现。
 *
 * <p>Redis Key 规范：
 * <ul>
 *   <li>{@code online:users:{jti}}        — OnlineUserInfo JSON，TTL = token 有效期</li>
 *   <li>{@code account:online:{accountId}} — 兼容旧写入端的集合。新反查按 online:deadline:u:{accountId} 中的逐项期限分页</li>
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
    private static final List<String> REVOKE = List.of(OnlineMaintenanceScripts.PENDING,
            OnlineMaintenanceScripts.ATTEMPTS, OnlineMaintenanceScripts.EXHAUSTED);

    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong exhausted = new AtomicLong();
    private final AtomicLong inconsistencies = new AtomicLong();
    private final AtomicLong repairsFailed = new AtomicLong();

    @Autowired
    void bindMetrics(MeterRegistry registry) {
        Gauge.builder("eagle.online.revocation.pending", pending, AtomicLong::get).register(registry);
        Gauge.builder("eagle.online.revocation.exhausted", exhausted, AtomicLong::get).register(registry);
        Gauge.builder("eagle.online.index.inconsistencies", inconsistencies, AtomicLong::get).register(registry);
        FunctionCounter.builder("eagle.online.repair.failures", repairsFailed, AtomicLong::get).register(registry);
    }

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
        requireConfirmed(apply(action, info, body, owner));
    }

    private long apply(String action, OnlineUserInfo info, String body, String owner) {
        String id = info.userId() != null ? "u:" + info.userId() : "n:" + info.username();
        String token = info.tokenId();
        var keys = List.of(OnlineIndexScripts.EPOCH, ONLINE_KEY_PREFIX + token, BLACKLIST_KEY_PREFIX + token,
                ACCOUNT_INDEX_PREFIX + info.userId(), OnlineIndexScripts.LEASE);
        Long changed = redisTemplate.execute(OnlineIndexScripts.UPDATE, keys, action, scope(info.tenantId()), id,
                token, ORDER.format(info.loginTime()) + "|" + token, body, Long.toString(info.expiresIn()), owner);
        return Objects.requireNonNull(changed);
    }

    private static void requireConfirmed(long changed) {
        if (changed != 1L) {
            throw new IllegalStateException("在线会话索引未确认");
        }
    }

    // 固定频率调度到虚拟线程，重建独占租约跨实例生效。只在缺少就绪标记时扫描。
    @Scheduled(fixedRate = 30000)
    public void rebuildIfNeeded() {
        String owner = UUID.randomUUID().toString();
        boolean acquired;
        try {
            acquired = Long.valueOf(1).equals(redisTemplate.execute(OnlineIndexScripts.BEGIN, BUILD, owner));
        } catch (RuntimeException failure) {
            repairsFailed.incrementAndGet();
            log.error("在线索引重建申请租约失败，原因={}", failure.getClass().getSimpleName());
            return;
        }
        if (!acquired) {
            return;
        }
        try (var cursor = redisTemplate.scan(ScanOptions.scanOptions().match(ONLINE_KEY_PREFIX + "*").count(100).build())) {
            int scanned = 0;
            while (cursor.hasNext()) {
                if (++scanned % 100 == 0) {
                    java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
                    if (Thread.currentThread().isInterrupted()) {
                        throw new IllegalStateException("会话回填已中断");
                    }
                }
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
            if (!Long.valueOf(1).equals(redisTemplate.execute(OnlineIndexScripts.FINISH, BUILD, owner))) {
                throw new IllegalStateException("在线会话重建租约已失效");
            }
        } catch (RuntimeException failure) {
            // 不输出含会话原文的解析异常。主动释放自身租约，避免坏键解除后仍被空锁 120 秒。
            repairsFailed.incrementAndGet();
            releaseRebuildLease(owner);
            log.error("在线索引重建中断，等待重试，原因={}", failure.getClass().getSimpleName());
        }
    }

    private void releaseRebuildLease(String owner) {
        try {
            redisTemplate.execute(OnlineIndexScripts.RELEASE, List.of(OnlineIndexScripts.LEASE), owner);
        } catch (RuntimeException ignored) {
            // 租约自带 120s TTL 兜底
        }
    }

    @Override
    public Page page(@Nullable String tenant, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        String group = scope(tenant);
        return query(() -> {
            String[] values = readPage(group, page, size);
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

    private String[] readPage(String group, int page, int size) {
        // 兼容旧版只写完黑名单即中断的状态。只修当前页，数据库删除留给后台补偿。
        for (int attempt = 0; attempt <= 8; attempt++) {
            String[] values = batch(OnlineIndexScripts.PAGE, INDEX, group,
                    Long.toString((long) page * size), Integer.toString(size));
            if (!"revoked".equals(values[0])) {
                return values;
            }
            beginRevocation(values[1]);
        }
        throw new IllegalStateException("在线页撤销补偿积压");
    }

    @Override
    public long count(@Nullable String tenant) {
        String group = scope(tenant);
        return query(() -> Objects.requireNonNull(redisTemplate.execute(OnlineIndexScripts.COUNT, INDEX, group)));
    }

    @Override
    public boolean belongsTo(String tenant, String tokenId) {
        // 强退前租户归属校验属于安全控制路径，不与普通看板读争夺 CacheLoadBudget。
        return executeRedis(() -> {
            String raw = redisTemplate.opsForValue().get(ONLINE_KEY_PREFIX + tokenId);
            if (raw == null) {
                return false;
            }
            OnlineUserInfo info = objectMapper.readValue(raw, OnlineUserInfo.class);
            return tokenId.equals(info.tokenId()) && tenant.equals(info.tenantId());
        });
    }

    private <T> T query(Supplier<T> loader) {
        return reads.load(() -> executeRedis(loader));
    }

    private <T> T executeRedis(Supplier<T> loader) {
        try {
            return loader.get();
        } catch (RuntimeException ex) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(ex);
        }
    }

    @Override
    public List<String> listJtisByAccount(Long accountId) {
        if (accountId == null) {
            return List.of();
        }
        // 账号冻结、注销、加黑撤销会话的关键路径不得被普通查询流量挤占。
        return executeRedis(() -> {
            var keys = List.of("online:deadline:u:" + accountId, ACCOUNT_INDEX_PREFIX + accountId);
            var jtis = new LinkedHashSet<String>();
            String cursor = "0";
            String mode = "";
            do {
                String[] batch = batch(OnlineMaintenanceScripts.REVERSE, keys, cursor, mode);
                cursor = batch[0];
                mode = batch[1];
                jtis.addAll(Arrays.asList(batch).subList(2, batch.length));
            } while (!"0".equals(cursor));
            return List.copyOf(jtis);
        });
    }

    private String[] batch(org.springframework.data.redis.core.script.DefaultRedisScript<String> script,
                           List<String> keys, String... args) {
        String raw = Objects.requireNonNull(redisTemplate.execute(script, keys, (Object[]) args));
        return objectMapper.readValue(raw, String[].class);
    }

    @Override
    public Set<Long> findOnlineAccountIds(@Nullable String tenant, Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return Set.of();
        }
        if (accountIds.size() > 100) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        String group = scope(tenant);
        return query(() -> {
            var args = new ArrayList<String>();
            args.add(group);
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
    @org.springframework.transaction.annotation.Transactional
    public void forceLogoutByStaff(String tokenId, long actorId, String requestId) {
        RevocationAudit.bind(jdbc, "STAFF_REVOKE", actorId, requestId);
        recordRevocationMeta(tokenId, "STAFF_REVOKE", Long.toString(actorId), requestId);
        forceLogout(tokenId);
    }

    @Override
    public void forceLogoutByUser(String tokenId, @Nullable Object actorId, @Nullable String requestId) {
        recordRevocationMeta(tokenId, "USER_LOGOUT", actorId == null ? "" : actorId.toString(),
                requestId == null ? "" : requestId);
        forceLogout(tokenId);
    }

    @Override
    public void forceLogout(String tokenId) {
        try {
            beginRevocation(tokenId);
            clearAuthorization(tokenId, null);
        } catch (RuntimeException ex) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(ex);
        }
    }

    private void beginRevocation(String tokenId) {
        String json = redisTemplate.opsForValue().get(ONLINE_KEY_PREFIX + tokenId);
        if (json == null) {
            var keys = List.of(OnlineIndexScripts.EPOCH, ONLINE_KEY_PREFIX + tokenId, BLACKLIST_KEY_PREFIX + tokenId,
                    ACCOUNT_INDEX_PREFIX + "missing", OnlineIndexScripts.LEASE);
            requireConfirmed(Objects.requireNonNull(redisTemplate.execute(OnlineIndexScripts.UPDATE, keys,
                    "logout", "global", "", tokenId, "", "", "0", "")));
        } else {
            update("logout", decode(tokenId, json), json, "");
        }
    }

    private OnlineUserInfo decode(String token, String body) {
        var info = objectMapper.readValue(body, OnlineUserInfo.class);
        if (!token.equals(info.tokenId())) {
            throw new IllegalStateException("在线会话标识不一致");
        }
        return info;
    }

    private record RevocationMeta(String action, String actor, String request) {}

    private void recordRevocationMeta(String tokenId, String action, String actor, String request) {
        try {
            var hashOps = redisTemplate.opsForHash();
            if (hashOps == null) {
                return;
            }
            hashOps.put(OnlineMaintenanceScripts.META, tokenId,
                    objectMapper.writeValueAsString(new RevocationMeta(action, actor, request)));
            redisTemplate.expire(OnlineMaintenanceScripts.META, java.time.Duration.ofDays(7));
        } catch (RuntimeException failure) {
            log.warn("写入撤销补偿审计上下文失败，原因={}", failure.getClass().getSimpleName());
        }
    }

    private @Nullable RevocationMeta readRevocationMeta(String tokenId) {
        try {
            var hashOps = redisTemplate.opsForHash();
            if (hashOps == null) {
                return null;
            }
            Object raw = hashOps.get(OnlineMaintenanceScripts.META, tokenId);
            if (raw instanceof String json && !json.isBlank()) {
                return objectMapper.readValue(json, RevocationMeta.class);
            }
        } catch (RuntimeException failure) {
            log.warn("读取撤销补偿审计上下文失败，回退默认归属，原因={}", failure.getClass().getSimpleName());
        }
        return null;
    }

    private void clearAuthorization(String token, @Nullable RevocationMeta meta) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                && Boolean.TRUE.equals(jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) connection ->
                        "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())))) {
            // 定时清理没有外层事务，设置来源和删除必须在同一条语句内完成；优先还原补偿元数据中的操作者归属。
            if (meta != null && !meta.action().isBlank()) {
                jdbc.update("""
                        WITH audit AS MATERIALIZED (
                            SELECT set_config('eagle.actor', ?, true),
                                   set_config('eagle.request', ?, true),
                                   set_config('eagle.revocation', ?, true)
                        )
                        DELETE FROM oauth2_authorization USING audit WHERE eagle_access_jti = ?
                        """, meta.actor(), meta.request(), meta.action(), token);
            } else {
                jdbc.update("""
                        WITH audit AS MATERIALIZED (SELECT set_config('eagle.revocation','BACKGROUND_CLEANUP',true))
                        DELETE FROM oauth2_authorization USING audit WHERE eagle_access_jti = ?
                        """, token);
            }
        } else {
            jdbc.update("DELETE FROM oauth2_authorization WHERE eagle_access_jti = ?", token);
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    acknowledge(token);
                }
            });
        } else if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            acknowledge(token);
        }
    }

    private void acknowledge(String token) {
        requireConfirmed(Objects.requireNonNull(redisTemplate.execute(OnlineMaintenanceScripts.ACK, REVOKE, token)));
    }

    @Scheduled(fixedRate = 1000)
    public void retryRevocations() {
        String[] claims;
        try {
            claims = batch(OnlineMaintenanceScripts.CLAIM, REVOKE);
        } catch (RuntimeException failure) {
            repairsFailed.incrementAndGet();
            log.warn("领取撤销补偿批次失败，原因={}", failure.getClass().getSimpleName());
            return;
        }
        pending.set(Long.parseLong(claims[0]));
        exhausted.set(Long.parseLong(claims[1]));
        inconsistencies.set(Long.parseLong(claims[2]));
        for (int i = 3; i < claims.length; i++) {
            try {
                String token = claims[i];
                String json = redisTemplate.opsForValue().get(ONLINE_KEY_PREFIX + token);
                if (json != null) {
                    update("cleanup", decode(token, json), json, "");
                }
                clearAuthorization(token, readRevocationMeta(token));
            } catch (RuntimeException failure) {
                repairsFailed.incrementAndGet();
                log.warn("撤销清理未确认，保留任务，原因={}", failure.getClass().getSimpleName());
            }
        }
    }

    // 后台轮转抽查会话原件，避免在计数、批查和分页请求上执行全库扫描。
    @Scheduled(fixedRate = 2000)
    public void auditSessions() {
        String[] keys;
        try {
            keys = batch(OnlineMaintenanceScripts.SAMPLE, List.of("online:v3:scan"));
        } catch (RuntimeException failure) {
            repairsFailed.incrementAndGet();
            log.warn("会话抽查扫描失败，原因={}", failure.getClass().getSimpleName());
            return;
        }
        for (int i = 1; i < keys.length; i++) {
            try {
                String body = redisTemplate.opsForValue().get(keys[i]);
                if (body == null) {
                    continue;
                }
                String token = keys[i].substring(ONLINE_KEY_PREFIX.length());
                long result = apply("inspect", decode(token, body), body, "");
                if (result == 2L) {
                    forceLogout(token);
                } else if (result == 3L) {
                    inconsistencies.set(1);
                    rebuildIfNeeded();
                    return;
                }
            } catch (RuntimeException failure) {
                repairsFailed.incrementAndGet();
                log.warn("会话抽查异常，原因={}", failure.getClass().getSimpleName());
            }
        }
    }

    @Override
    public boolean isBlacklisted(String jti) {
        try {
            Boolean exists = redisTemplate.hasKey(BLACKLIST_KEY_PREFIX + jti);
            if (exists == null) {
                throw new IllegalStateException("Redis 未确认令牌黑名单状态");
            }
            return exists;
        } catch (Exception e) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(e);
        }
    }
}
