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

import java.lang.reflect.Method;
import java.time.Duration;

/**
 * 幂等性 AOP 切面。
 *
 * <p>拦截所有标注了 {@link Idempotent} 的方法，根据模式执行幂等校验：
 * <ul>
 *   <li>{@link IdempotencyMode#TOKEN}：从请求 Header 取 Token，原子性判断是否已被使用</li>
 *   <li>{@link IdempotencyMode#BUSINESS_KEY}：委托 {@link IdempotencyBusinessKeyResolver} 解析业务键，Redis setNX 防重</li>
 *   <li>{@link IdempotencyMode#RESULT_CACHE}：首次执行成功后缓存响应结果，重复请求直接返回缓存结果</li>
 * </ul>
 *
 * @author sunshixiong
 */
@Slf4j
@Aspect
public class IdempotencyAspect {

    private static final String RESULT_TYPE_SUFFIX = ":type";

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
        if (!StringUtils.hasText(token)) {
            log.warn("Idempotency token missing, header: {}", idempotent.tokenHeader());
            throw IdempotencyErrorCode.IDEMPOTENCY_TOKEN_MISSING.toDomainException();
        }

        String redisKey = IdempotencyKeyBuilder.buildKey(properties.getKeyPrefix(), "token", token);
        RBucket<String> bucket = redissonClient.getBucket(redisKey);

        boolean consumed = bucket.delete();
        if (!consumed) {
            log.warn("Idempotency token invalid or already consumed: {}", token);
            throw IdempotencyErrorCode.IDEMPOTENCY_TOKEN_INVALID.toDomainException();
        }

        log.debug("Idempotency token consumed: {}", token);
        return joinPoint.proceed();
    }

    private Object handleResultCacheMode(ProceedingJoinPoint joinPoint, Idempotent idempotent)
            throws Throwable {
        String token = tokenResolver.resolveToken(idempotent.tokenHeader());
        if (!StringUtils.hasText(token)) {
            log.warn("RESULT_CACHE: idempotency token missing, header: {}", idempotent.tokenHeader());
            throw IdempotencyErrorCode.IDEMPOTENCY_TOKEN_MISSING.toDomainException();
        }

        String resultKey = IdempotencyKeyBuilder.buildKey(properties.getKeyPrefix(), "result", token);
        String typeKey = resultKey + RESULT_TYPE_SUFFIX;

        RBucket<String> resultBucket = redissonClient.getBucket(resultKey);
        RBucket<String> typeBucket = redissonClient.getBucket(typeKey);

        String cachedJson = resultBucket.get();
        String cachedTypeName = typeBucket.get();

        if (StringUtils.hasText(cachedJson) && StringUtils.hasText(cachedTypeName)) {
            log.debug("RESULT_CACHE hit for token: {}, type: {}", token, cachedTypeName);
            try {
                Class<?> returnType = Class.forName(cachedTypeName);
                return objectMapper.readValue(cachedJson, returnType);
            } catch (Exception ex) {
                log.warn("RESULT_CACHE deserialization failed for token: {}, fallback to proceed. cause: {}",
                        token, ex.getMessage());
            }
        }

        Object result = joinPoint.proceed();

        if (result != null) {
            MethodSignature signature = (MethodSignature) joinPoint.getSignature();
            Method method = signature.getMethod();
            String returnTypeName = method.getReturnType().getName();
            try {
                String json = objectMapper.writeValueAsString(result);
                long ttl = properties.getResultCacheSeconds();
                resultBucket.set(json, Duration.ofSeconds(ttl));
                typeBucket.set(returnTypeName, Duration.ofSeconds(ttl));
                log.debug("RESULT_CACHE stored for token: {}, type: {}, ttl: {}s", token, returnTypeName, ttl);
            } catch (Exception ex) {
                log.warn("RESULT_CACHE serialization failed for token: {}, type: {}. cause: {}",
                        token, returnTypeName, ex.getMessage());
            }
        }

        return result;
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
