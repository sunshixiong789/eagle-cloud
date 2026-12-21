package com.eagle.auth.core.infrastructure.cache;

import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.auth.core.domain.port.BlacklistCacheStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * BlacklistCacheStore 的 Redis Set 实现
 *
 * <p>Key 格式：{@code auth:blacklist:{TYPE}}
 *
 * @author sunshixiong
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisBlacklistCacheStore implements BlacklistCacheStore {

    private static final String KEY_PREFIX = "auth:blacklist:";

    private final StringRedisTemplate redisTemplate;

    @Override
    public void add(BlacklistType type, String value) {
        try {
            redisTemplate.opsForSet().add(key(type), value);
        } catch (Exception e) {
            log.warn("blacklist cache add failed: type={}, reason={}", type, e.getClass().getSimpleName());
        }
    }

    @Override
    public void remove(BlacklistType type, String value) {
        try {
            redisTemplate.opsForSet().remove(key(type), value);
        } catch (Exception e) {
            log.warn("blacklist cache remove failed: type={}, reason={}", type, e.getClass().getSimpleName());
        }
    }

    @Override
    public Membership membership(BlacklistType type, String value) {
        try {
            Boolean hit = redisTemplate.opsForSet().isMember(key(type), value);
            if (hit == null) {
                return Membership.UNKNOWN;
            }
            return hit ? Membership.PRESENT : Membership.ABSENT;
        } catch (Exception e) {
            log.warn("blacklist cache check failed (DB result retained): type={}, reason={}", type, e.getClass().getSimpleName());
            return Membership.UNKNOWN;
        }
    }

    private String key(BlacklistType type) {
        return KEY_PREFIX + type.name();
    }
}
