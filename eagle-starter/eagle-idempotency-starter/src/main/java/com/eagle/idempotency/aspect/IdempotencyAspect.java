package com.eagle.idempotency.aspect;

import com.eagle.idempotency.annotation.IdempotencyMode;
import com.eagle.idempotency.annotation.Idempotent;
import com.eagle.idempotency.exception.IdempotencyErrorCode;
import com.eagle.idempotency.properties.IdempotencyProperties;
import com.eagle.idempotency.support.IdempotencyKeyBuilder;
import com.eagle.idempotency.support.IdempotencyTokenResolver;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.context.ApplicationContext;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import org.redisson.api.RScript;
import org.redisson.client.codec.StringCodec;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.time.Duration;

/**
 * 幂等性 AOP 切面。
 *
 * <p>拦截所有标注了 {@link Idempotent} 的方法，根据模式执行幂等校验：
 * <ul>
 *   <li>{@link IdempotencyMode#TOKEN}：从请求 Header 取 Token，原子性判断是否已被使用</li>
 *   <li>{@link IdempotencyMode#BUSINESS_KEY}：委托 {@link IdempotencyBusinessKeyResolver} 解析业务键，Redis setNX 防重</li>
 *   <li>{@link IdempotencyMode#RESULT_CACHE}：首次执行成功后缓存响应结果，同主体同请求完成后返回缓存结果，处理中或冲突时拒绝</li>
 * </ul>
 *
 * @author sunshixiong
 */
@Slf4j
@Aspect
public class IdempotencyAspect {

    // 旧请求完成时租约可能已过期，不能覆盖另一个请求的结果。
    private static final String COMPLETE = """
            if redis.call('get', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('set', KEYS[1], ARGV[2], 'EX', ARGV[3])
            return 1
            """;

    private final RedissonClient redissonClient;
    private final IdempotencyProperties properties;
    private final IdempotencyTokenResolver tokenResolver;
    private final ObjectMapper objectMapper;
    private final IdempotencyBusinessKeyResolver businessKeyResolver;

    public IdempotencyAspect(
            RedissonClient redissonClient,
            IdempotencyProperties properties,
            IdempotencyTokenResolver tokenResolver,
            ObjectMapper objectMapper,
            ApplicationContext applicationContext) {
        this.redissonClient = redissonClient;
        this.properties = properties;
        this.tokenResolver = tokenResolver;
        this.objectMapper = objectMapper;
        this.businessKeyResolver = new IdempotencyBusinessKeyResolver(applicationContext);
    }

    @Around("@annotation(idempotent)")
    public Object around(ProceedingJoinPoint joinPoint, Idempotent idempotent) throws Throwable {
        return switch (idempotent.mode()) {
            case TOKEN -> handleTokenModeAndProceed(joinPoint, idempotent);
            case RESULT_CACHE -> handleResultCacheMode(joinPoint, idempotent);
            default -> {
                handleBusinessKeyMode(joinPoint, idempotent);
                yield joinPoint.proceed();
            }
        };
    }

    private Object handleTokenModeAndProceed(ProceedingJoinPoint joinPoint, Idempotent idempotent)
            throws Throwable {
        String token = tokenResolver.resolveToken(idempotent.tokenHeader());
        if (token == null || token.isBlank()) {
            log.warn("Idempotency token missing, header: {}", idempotent.tokenHeader());
            throw IdempotencyErrorCode.IDEMPOTENCY_TOKEN_MISSING.toDomainException();
        }

        String redisKey = IdempotencyKeyBuilder.buildKey(properties.getKeyPrefix(), "token", token);
        RBucket<String> bucket = redissonClient.getBucket(redisKey);

        boolean consumed = bucket.delete();
        if (!consumed) {
            log.warn("Idempotency token invalid or already consumed");
            throw IdempotencyErrorCode.IDEMPOTENCY_TOKEN_INVALID.toDomainException();
        }

        return joinPoint.proceed();
    }

    private Object handleResultCacheMode(ProceedingJoinPoint joinPoint, Idempotent idempotent)
            throws Throwable {
        String token = tokenResolver.resolveToken(idempotent.tokenHeader());
        if (token == null || token.isBlank()) {
            log.warn("RESULT_CACHE: idempotency token missing, header: {}", idempotent.tokenHeader());
            throw IdempotencyErrorCode.IDEMPOTENCY_TOKEN_MISSING.toDomainException();
        }

        String subject = tokenResolver.resolveSubject();
        if (subject == null || subject.isBlank()) {
            throw IdempotencyErrorCode.IDEMPOTENCY_TOKEN_INVALID.toDomainException();
        }
        var method = ((MethodSignature) joinPoint.getSignature()).getMethod();
        String scope = digest(objectMapper.writeValueAsBytes(List.of(subject, method.toGenericString(), token)));
        String key = IdempotencyKeyBuilder.buildKey(properties.getKeyPrefix(), "result-v2", scope);
        String request = digest(objectMapper.writeValueAsBytes(joinPoint.getArgs()));
        String owner = "pending:" + request + ":" + UUID.randomUUID();
        String done = "done:" + request + ":";
        Duration ttl = Duration.ofSeconds(properties.getResultCacheSeconds());
        if (!ttl.isPositive()) {
            throw new IllegalStateException("幂等结果有效期必须为正");
        }
        RBucket<String> bucket = redissonClient.getBucket(key, StringCodec.INSTANCE);
        if (!bucket.setIfAbsent(owner, ttl)) {
            String state = bucket.get();
            if (state == null || !state.startsWith(done)) {
                throw IdempotencyErrorCode.IDEMPOTENCY_DUPLICATE_REQUEST.toConflictException();
            }
            try {
                return objectMapper.readValue(state.substring(done.length()),
                        objectMapper.constructType(method.getGenericReturnType()));
            } catch (RuntimeException invalid) {
                throw IdempotencyErrorCode.IDEMPOTENCY_DUPLICATE_REQUEST.toConflictException();
            }
        }

        // 异常未必代表副作用已回滚，保留占位到过期。业务持久层仍须用唯一键保证跨窗口幂等。
        Object result = joinPoint.proceed();
        boolean stored;
        try {
            String value = done + objectMapper.writeValueAsString(result);
            Long changed = redissonClient.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE,
                    COMPLETE, RScript.ReturnType.LONG, List.of(key), owner, value, Long.toString(ttl.toSeconds()));
            stored = Long.valueOf(1).equals(changed);
        } catch (RuntimeException failure) {
            log.warn("幂等结果写回未确认，保留原占位，原因={}", failure.getClass().getSimpleName());
            stored = false;
        }
        if (!stored) {
            throw IdempotencyErrorCode.IDEMPOTENCY_DUPLICATE_REQUEST.toConflictException();
        }
        return result;
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void handleBusinessKeyMode(ProceedingJoinPoint joinPoint, Idempotent idempotent) {
        String businessKey = businessKeyResolver.resolve(joinPoint, idempotent);

        if (!StringUtils.hasText(businessKey)) {
            log.error("BUSINESS_KEY mode: resolved business key is empty. "
                    + "Please provide key(), keyExtractor(), or annotate fields with @IdempotencyKey");
            throw IdempotencyErrorCode.IDEMPOTENCY_DUPLICATE_REQUEST.toDomainException();
        }

        String redisKey = IdempotencyKeyBuilder.buildKey(properties.getKeyPrefix(), "biz", businessKey);
        RBucket<String> bucket = redissonClient.getBucket(redisKey);

        boolean isFirst = bucket.setIfAbsent("1", Duration.ofSeconds(properties.getResultCacheSeconds()));
        if (!isFirst) {
            log.warn("Duplicate request detected for business key: {}", businessKey);
            throw IdempotencyErrorCode.IDEMPOTENCY_DUPLICATE_REQUEST.toDomainException();
        }

        log.debug("Business key idempotency check passed: {}", businessKey);
    }
}
