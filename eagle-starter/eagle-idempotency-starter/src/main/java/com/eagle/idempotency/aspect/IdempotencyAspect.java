package com.eagle.idempotency.aspect;

import com.eagle.idempotency.annotation.IdempotencyMode;
import com.eagle.idempotency.annotation.Idempotent;
import com.eagle.idempotency.exception.IdempotencyErrorCode;
import com.eagle.idempotency.properties.IdempotencyProperties;
import com.eagle.idempotency.support.IdempotencyKeyBuilder;
import com.eagle.idempotency.support.IdempotencyTokenResolver;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.jspecify.annotations.Nullable;
import org.redisson.api.RBucket;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;
import org.springframework.validation.Errors;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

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

    private static final boolean SERVLET_PRESENT =
            ClassUtils.isPresent("jakarta.servlet.ServletRequest", IdempotencyAspect.class.getClassLoader());
    private static final boolean WEB_PRESENT =
            ClassUtils.isPresent("org.springframework.http.ResponseEntity", IdempotencyAspect.class.getClassLoader());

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
    public @Nullable Object around(ProceedingJoinPoint joinPoint, Idempotent idempotent) throws Throwable {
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

    private @Nullable Object handleResultCacheMode(ProceedingJoinPoint joinPoint, Idempotent idempotent)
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
        Method method = ((MethodSignature) joinPoint.getSignature()).getMethod();
        String scope = digest(objectMapper.writeValueAsBytes(List.of(subject, method.toGenericString(), token)));
        String key = IdempotencyKeyBuilder.buildKey(properties.getKeyPrefix(), "result-v2", scope);
        String request = requestDigest(joinPoint.getArgs());
        String owner = "pending:" + request + ":" + UUID.randomUUID();
        String done = "done:" + request + ":";
        Duration ttl = Duration.ofSeconds(properties.getResultCacheSeconds());
        if (!ttl.isPositive()) {
            throw new IllegalStateException("幂等结果有效期必须为正");
        }
        Duration lease = Duration.ofSeconds(properties.getProcessingLeaseSeconds());
        if (!lease.isPositive()) {
            throw new IllegalStateException("幂等处理租约必须为正");
        }
        RBucket<String> bucket = redissonClient.getBucket(key, StringCodec.INSTANCE);
        if (!bucket.setIfAbsent(owner, lease)) {
            String state = bucket.get();
            if (state == null || !state.startsWith(done)) {
                throw IdempotencyErrorCode.IDEMPOTENCY_DUPLICATE_REQUEST.toConflictException();
            }
            try {
                return deserializeResult(state.substring(done.length()), method);
            } catch (RuntimeException invalid) {
                throw IdempotencyErrorCode.IDEMPOTENCY_DUPLICATE_REQUEST.toConflictException();
            }
        }

        // 异常未必代表副作用已回滚，保留短期处理租约到过期。业务持久层仍须用唯一键保证跨窗口幂等。
        Object result = joinPoint.proceed();
        boolean stored;
        try {
            String value = done + serializeResult(result);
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

    private String requestDigest(@Nullable Object @Nullable [] args) {
        ArrayNode normalized = objectMapper.createArrayNode();
        if (args != null) {
            for (Object arg : args) {
                if (isNonPayloadArg(arg)) {
                    continue;
                }
                normalized.add(normalizeArg(arg));
            }
        }
        return digest(objectMapper.writeValueAsString(normalized).getBytes(StandardCharsets.UTF_8));
    }

    private boolean isNonPayloadArg(@Nullable Object arg) {
        if (arg == null) {
            return false;
        }
        if (arg instanceof Principal
                || arg instanceof InputStream
                || arg instanceof OutputStream
                || arg instanceof Reader
                || arg instanceof Writer) {
            return true;
        }
        if (SERVLET_PRESENT && ServletTypeSupport.isServletArg(arg)) {
            return true;
        }
        return WEB_PRESENT && WebSupport.isIgnoredArg(arg);
    }

    private JsonNode normalizeArg(@Nullable Object arg) {
        if (arg == null) {
            return objectMapper.nullNode();
        }
        if (WEB_PRESENT && WebSupport.isMultipartFile(arg)) {
            return canonicalizeNode(objectMapper.valueToTree(WebSupport.multipartSummary(arg)));
        }
        if (arg instanceof Set<?> set) {
            List<JsonNode> items = new ArrayList<>(set.size());
            for (Object item : set) {
                items.add(normalizeArg(item));
            }
            items.sort(Comparator.comparing(objectMapper::writeValueAsString));
            ArrayNode array = objectMapper.createArrayNode();
            items.forEach(array::add);
            return array;
        }
        if (arg instanceof Map<?, ?> map) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                sorted.put(String.valueOf(entry.getKey()), normalizeArg(entry.getValue()));
            }
            ObjectNode object = objectMapper.createObjectNode();
            sorted.forEach(object::set);
            return object;
        }
        if (arg instanceof Collection<?> collection) {
            ArrayNode array = objectMapper.createArrayNode();
            for (Object item : collection) {
                array.add(normalizeArg(item));
            }
            return array;
        }
        if (arg.getClass().isArray()) {
            int length = Array.getLength(arg);
            ArrayNode array = objectMapper.createArrayNode();
            for (int i = 0; i < length; i++) {
                array.add(normalizeArg(Array.get(arg, i)));
            }
            return array;
        }
        return canonicalizeNode(objectMapper.valueToTree(arg));
    }

    private JsonNode canonicalizeNode(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            for (Map.Entry<String, JsonNode> entry : obj.properties()) {
                sorted.put(entry.getKey(), canonicalizeNode(entry.getValue()));
            }
            ObjectNode copy = objectMapper.createObjectNode();
            sorted.forEach(copy::set);
            return copy;
        }
        if (node instanceof ArrayNode arr) {
            ArrayNode copy = objectMapper.createArrayNode();
            for (JsonNode child : arr) {
                copy.add(canonicalizeNode(child));
            }
            return copy;
        }
        return node;
    }

    private String serializeResult(@Nullable Object result) {
        if (WEB_PRESENT && WebSupport.isResponseEntity(result)) {
            return WebSupport.serializeResponseEntity(objectMapper, Objects.requireNonNull(result));
        }
        return objectMapper.writeValueAsString(result);
    }

    private @Nullable Object deserializeResult(String payload, Method method) {
        Class<?> returnType = method.getReturnType();
        if (returnType == void.class || returnType == Void.class) {
            return null;
        }
        if (WEB_PRESENT && WebSupport.isResponseEntityReturnType(returnType)) {
            return WebSupport.deserializeResponseEntity(objectMapper, payload, method.getGenericReturnType());
        }
        return objectMapper.readValue(payload, objectMapper.constructType(method.getGenericReturnType()));
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record CachedResponseEntity(
            int status,
            Map<String, List<String>> headers,
            @Nullable String bodyJson) {
    }

    private static final class ServletTypeSupport {

        private static boolean isServletArg(Object arg) {
            return arg instanceof ServletRequest || arg instanceof ServletResponse;
        }
    }

    private static final class WebSupport {

        private static boolean isIgnoredArg(Object arg) {
            return arg instanceof Errors || arg instanceof WebRequest;
        }

        private static boolean isMultipartFile(Object arg) {
            return arg instanceof MultipartFile;
        }

        private static Map<String, Object> multipartSummary(Object arg) {
            MultipartFile file = (MultipartFile) arg;
            Map<String, Object> summary = new TreeMap<>();
            summary.put("contentType", Objects.toString(file.getContentType(), ""));
            summary.put("originalFilename", Objects.toString(file.getOriginalFilename(), ""));
            summary.put("size", file.getSize());
            return summary;
        }

        private static boolean isResponseEntity(@Nullable Object result) {
            return result instanceof ResponseEntity<?>;
        }

        private static boolean isResponseEntityReturnType(Class<?> returnType) {
            return ResponseEntity.class.isAssignableFrom(returnType);
        }

        private static String serializeResponseEntity(ObjectMapper mapper, Object result) {
            ResponseEntity<?> entity = (ResponseEntity<?>) result;
            Map<String, List<String>> headers = new LinkedHashMap<>();
            entity.getHeaders().forEach((name, values) -> headers.put(name, List.copyOf(values)));
            String bodyJson = entity.getBody() == null ? null : mapper.writeValueAsString(entity.getBody());
            return mapper.writeValueAsString(new CachedResponseEntity(
                    entity.getStatusCode().value(), headers, bodyJson));
        }

        private static Object deserializeResponseEntity(
                ObjectMapper mapper, String json, Type genericReturnType) {
            CachedResponseEntity cached = mapper.readValue(json, CachedResponseEntity.class);
            HttpHeaders headers = new HttpHeaders();
            cached.headers().forEach(headers::addAll);
            Object body = null;
            if (cached.bodyJson() != null) {
                Type bodyType = Object.class;
                if (genericReturnType instanceof ParameterizedType pt
                        && pt.getActualTypeArguments().length == 1) {
                    bodyType = pt.getActualTypeArguments()[0];
                }
                body = mapper.readValue(cached.bodyJson(), mapper.constructType(bodyType));
            }
            return new ResponseEntity<>(body, headers, HttpStatusCode.valueOf(cached.status()));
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
