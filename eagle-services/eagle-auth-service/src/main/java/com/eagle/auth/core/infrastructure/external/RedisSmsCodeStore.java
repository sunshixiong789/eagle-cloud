package com.eagle.auth.core.infrastructure.external;

import com.eagle.common.exception.codes.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

@Component
@RequiredArgsConstructor
class RedisSmsCodeStore implements SmsCodeStore {

    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
            if not redis.call('SET', KEYS[1], ARGV[1], 'EX', 60, 'NX') then return 0 end
            redis.call('HSET', KEYS[2], 'attempt', ARGV[1], 'digest', ARGV[2])
            redis.call('EXPIRE', KEYS[2], 300)
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> CANCEL = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then redis.call('DEL', KEYS[1]) end
            if redis.call('HGET', KEYS[2], 'attempt') == ARGV[1] then redis.call('DEL', KEYS[2]) end
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> CONSUME = new DefaultRedisScript<>("""
            local expected = redis.call('HGET', KEYS[2], 'digest')
            if not expected then return 0 end
            if expected ~= ARGV[1] then
              if redis.call('HINCRBY', KEYS[2], 'failures', 1) >= 5 then
                redis.call('DEL', KEYS[2])
              end
              return 0
            end
            return redis.call('DEL', KEYS[2])
            """, Long.class);

    private final StringRedisTemplate redis;

    @Override
    public boolean reserve(String phone, String code, String attempt) {
        return execute(RESERVE, phone, attempt, digest(phone + ":" + code));
    }

    @Override
    public void cancel(String phone, String attempt) {
        execute(CANCEL, phone, attempt);
    }

    @Override
    public boolean consume(String phone, String code) {
        return execute(CONSUME, phone, digest(phone + ":" + code));
    }

    private boolean execute(DefaultRedisScript<Long> script, String phone, String... args) {
        // 同一手机号的两个键必须落在同一 Redis Cluster 槽。
        String prefix = "auth:sms:{" + digest(phone) + "}:";
        try {
            Long result = redis.execute(script, List.of(prefix + "rate", prefix + "code"), (Object[]) args);
            if (result == null) {
                throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
            }
            return result == 1;
        } catch (DataAccessException ex) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException(ex);
        }
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
