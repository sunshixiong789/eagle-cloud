package com.eagle.system.message.announcement.infrastructure.cache;

import com.eagle.common.util.CacheLoadBudget;
import com.eagle.redis.util.TenantRedisKeyResolver;
import com.eagle.system.message.announcement.application.dto.AnnouncementSnapshot;
import com.eagle.system.message.announcement.application.port.AnnouncementCachePort;
import com.eagle.system.message.announcement.domain.model.Announcement;
import com.eagle.system.message.announcement.domain.repository.AnnouncementRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.redisson.api.RBucket;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;

/**
 * 公告缓存服务——所有用户读取共用。
 *
 * <p>缓存模型（Cache-Aside）：
 * <ul>
 *   <li>{@code announcement:active:v2:}：当前所有有效公告的 JSON 列表，TTL {@value #ACTIVE_CACHE_TTL_SECONDS}s</li>
 *   <li>{@code announcement:cursor:v3:{userId}}：固定宽度本地时间，仅缓存 10 秒，拒写时按短窗口回源，不读取旧长效键</li>
 * </ul>
 *
 * <p>读取策略：先 Redis，未命中时回库重建。旧游标按原 TTL 自然过期。
 *
 * <p>失效策略：发布/撤回时主动调 {@link #invalidateActiveCache()}，下次读 miss 重建。
 * 不直接修改缓存数据是因为：
 * <ol>
 *   <li>多实例部署下原子性难保证</li>
 *   <li>"发布/撤回"是低频操作，惰性重建简单可靠</li>
 * </ol>
 *
 * @author sunshixiong
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnnouncementCache implements AnnouncementCachePort {

    static final String ACTIVE_KEY = "announcement:active:v2:";
    static final String CURSOR_KEY_PREFIX = "announcement:cursor:v3:";
    static final long ACTIVE_CACHE_TTL_SECONDS = 60;
    static final long CURSOR_CACHE_TTL_SECONDS = 10;
    private static final DateTimeFormatter CURSOR_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSSSS", Locale.ROOT);

    // 固定宽度字符串按时间顺序比较，避免 Lua 浮点数损失精度。迟到的读回填不能覆盖更新的已读位置。
    static final String ADVANCE_CURSOR = """
            local current = redis.call('GET', KEYS[1])
            if current and #current == #ARGV[1] and current >= ARGV[1] then return 0 end
            redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2])
            return 1
            """;

    private static final TypeReference<List<AnnouncementSnapshot>> SNAPSHOT_LIST_TYPE =
            new TypeReference<>() {};

    private final CacheLoadBudget activeLoads = new CacheLoadBudget(2);
    private final RedissonClient redissonClient;
    private final AnnouncementRepository announcementRepository;
    private final ObjectMapper objectMapper;

    @Override
    public List<AnnouncementSnapshot> loadActive(LocalDateTime asOf) {
        String key = activeKey();
        try {
            RBucket<String> bucket = redissonClient.getBucket(key);
            String cached = bucket.get();
            if (cached != null) {
                return objectMapper.readValue(cached, SNAPSHOT_LIST_TYPE);
            }
        } catch (RedisException | tools.jackson.core.JacksonException ex) {
            log.warn("公告快照读取失败，将限流回源，原因={}", ex.getClass().getSimpleName());
        }
        return activeLoads.load(() -> {
            long started = System.nanoTime();
            var boundary = announcementRepository.nextPublication(asOf);
            List<AnnouncementSnapshot> snapshots = announcementRepository.findAllActive(asOf)
                    .stream().map(AnnouncementSnapshot::of).toList();
            try {
                String json = objectMapper.writeValueAsString(snapshots);
                // 预留写入与时钟偏差窗口。临近生效时跳过回填，不能把空快照缓存到生效之后。
                Duration ttl = boundary.map(next -> Duration.between(asOf, next)
                                .minusNanos(System.nanoTime() - started).minusSeconds(1))
                        .orElse(Duration.ofSeconds(ACTIVE_CACHE_TTL_SECONDS));
                if (ttl.toMillis() > 0) {
                    redissonClient.<String>getBucket(key).set(json,
                            Duration.ofMillis(Math.min(ttl.toMillis(), ACTIVE_CACHE_TTL_SECONDS * 1000)));
                }
            } catch (RedisException | tools.jackson.core.JacksonException ex) {
                log.warn("公告快照写入失败，返回权威数据，原因={}", ex.getClass().getSimpleName());
            }
            return snapshots;
        });
    }

    @Override
    public void invalidateActiveCache() {
        String key = activeKey();
        redissonClient.getBucket(key).delete();
        log.debug("announcement active cache invalidated: key={}", key);
    }

    @Override
    public @Nullable LocalDateTime getCursor(Long userId) {
        String key = cursorKey(userId);
        try {
            String value = redissonClient.<String>getBucket(key, StringCodec.INSTANCE).get();
            return value == null ? null : LocalDateTime.parse(value, CURSOR_FORMAT);
        } catch (RedisException | DateTimeParseException ex) {
            log.warn("读取公告游标失败，将从数据库恢复，原因={}", ex.getClass().getSimpleName());
            return null;
        }
    }

    @Override
    public void setCursor(Long userId, LocalDateTime time) {
        String key = cursorKey(userId);
        String value = CURSOR_FORMAT.format(time);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    advanceCursor(key, value);
                }
            });
        } else if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            advanceCursor(key, value);
        }
    }

    private void advanceCursor(String key, String value) {
        try {
            redissonClient.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE,
                    ADVANCE_CURSOR, RScript.ReturnType.LONG, List.of(key),
                    value, Long.toString(CURSOR_CACHE_TTL_SECONDS));
        } catch (RedisException ex) {
            log.warn("公告游标已提交，Redis 更新失败，原因={}", ex.getClass().getSimpleName());
        }
    }

    private String activeKey() {
        String tenant = com.eagle.common.tenant.TenantRuntime.isEnabled()
                ? com.eagle.common.tenant.TenantContextHolder.getTenantId()
                : com.eagle.datajpa.tenant.JpaTenantScope.singleTenantIdentifier();
        long revision = announcementRepository.revision(java.util.Objects.requireNonNull(tenant));
        return TenantRedisKeyResolver.qualify(ACTIVE_KEY + revision);
    }

    private String cursorKey(Long userId) {
        return TenantRedisKeyResolver.qualify(CURSOR_KEY_PREFIX + userId);
    }
}
