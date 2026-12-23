package com.eagle.idempotency;

import com.eagle.common.exception.DomainException;
import com.eagle.idempotency.annotation.IdempotencyKey;
import com.eagle.idempotency.annotation.IdempotencyMode;
import com.eagle.idempotency.annotation.Idempotent;
import com.eagle.idempotency.aspect.IdempotencyAspect;
import com.eagle.idempotency.properties.IdempotencyProperties;
import tools.jackson.databind.ObjectMapper;
import com.eagle.idempotency.support.ServletIdempotencyTokenResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.context.ApplicationContext;

import com.eagle.common.exception.ConflictException;
import org.redisson.client.codec.StringCodec;
import org.redisson.api.RScript;
import java.util.concurrent.atomic.AtomicReference;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * {@link IdempotencyAspect} 单元测试。
 *
 * <p>通过直接调用 {@code around()} 方法，配合 mock 的 {@link Idempotent} 注解和
 * {@link ProceedingJoinPoint}，覆盖 TOKEN / BUSINESS_KEY / RESULT_CACHE 三种模式。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("IdempotencyAspect")
class IdempotencyAspectTest {

    private static final String TOKEN_HEADER = "X-Idempotency-Token";
    private static final String SAMPLE_TOKEN = "abc123token";
    private static final String KEY_PREFIX = "eagle:idempotency:";

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private HttpServletRequest request;

    @Mock
    private ApplicationContext applicationContext;

    @Mock
    private ProceedingJoinPoint joinPoint;

    @Mock
    private MethodSignature methodSignature;

    @SuppressWarnings("rawtypes")
    @Mock
    private RBucket bucket;

    private IdempotencyAspect aspect;
    private IdempotencyProperties properties;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        properties = new IdempotencyProperties();
        properties.setKeyPrefix(KEY_PREFIX);
        properties.setTokenExpireSeconds(300);
        properties.setResultCacheSeconds(86400);
        objectMapper = new ObjectMapper();
        aspect = new IdempotencyAspect(redissonClient, properties,
                new ServletIdempotencyTokenResolver(request), objectMapper, applicationContext);
    }

    // ==================== TOKEN 模式 ====================

    /**
     * 构建 {@link Idempotent} mock 注解。
     *
     * @param mode        幂等模式
     * @param key         SpEL 表达式（BUSINESS_KEY 模式）
     * @param tokenHeader Token Header 名称
     * @param extractor   keyExtractor Bean 名称
     * @return mock 后的 {@link Idempotent} 实例
     */
    private Idempotent buildAnnotation(IdempotencyMode mode, String key,
                                       String tokenHeader, String extractor) {
        Idempotent annotation = mock(Idempotent.class, withSettings().strictness(Strictness.LENIENT));
        when(annotation.mode()).thenReturn(mode);
        when(annotation.key()).thenReturn(key);
        when(annotation.tokenHeader()).thenReturn(tokenHeader);
        when(annotation.keyExtractor()).thenReturn(extractor);
        return annotation;
    }

    // ==================== BUSINESS_KEY 模式 ====================

    /**
     * 用于反射获取方法签名。
     */
    @SuppressWarnings("unused")
    static class SampleService {
        public String doWork() {
            return "work";
        }

        public org.springframework.http.ResponseEntity<SamplePayload> createEntity() {
            return org.springframework.http.ResponseEntity.status(201).body(new SamplePayload("ok", 1));
        }
    }

    record SamplePayload(String name, int count) {
    }

    // ==================== RESULT_CACHE 模式 ====================

    /**
     * 带 @IdempotencyKey 注解的测试 DTO。
     */
    static class SampleRequest {

        @IdempotencyKey
        private final String orderNo;

        @IdempotencyKey
        private final Long userId;

        SampleRequest(String orderNo, Long userId) {
            this.orderNo = orderNo;
            this.userId = userId;
        }
    }

    // ==================== @IdempotencyKey 字段扫描 ====================

    @Nested
    @DisplayName("TOKEN 模式")
    class TokenMode {

        @Test
        @DisplayName("shouldProceedWhenTokenConsumedSuccessfully — bucket.delete() 返回 true 时正常放行")
        @SuppressWarnings("unchecked")
        void shouldProceedWhenTokenConsumedSuccessfully() throws Throwable {
            Idempotent annotation = buildAnnotation(IdempotencyMode.TOKEN, "", TOKEN_HEADER, "");
            String expectedResult = "ok";

            when(request.getHeader(TOKEN_HEADER)).thenReturn(SAMPLE_TOKEN);
            when(redissonClient.getBucket(KEY_PREFIX + "token:" + SAMPLE_TOKEN)).thenReturn(bucket);
            when(bucket.delete()).thenReturn(true);
            when(joinPoint.proceed()).thenReturn(expectedResult);

            Object result = aspect.around(joinPoint, annotation);

            assertEquals(expectedResult, result);
            verify(joinPoint).proceed();
        }

        @Test
        @DisplayName("shouldThrowWhenTokenMissing — 无 Token 时抛出 DomainException")
        void shouldThrowWhenTokenMissing() {
            Idempotent annotation = buildAnnotation(IdempotencyMode.TOKEN, "", TOKEN_HEADER, "");

            when(request.getHeader(TOKEN_HEADER)).thenReturn(null);

            assertThrows(DomainException.class, () -> aspect.around(joinPoint, annotation));
        }

        @Test
        @DisplayName("shouldThrowWhenTokenAlreadyConsumed — bucket.delete() 返回 false 时抛出 DomainException")
        @SuppressWarnings("unchecked")
        void shouldThrowWhenTokenAlreadyConsumed() {
            Idempotent annotation = buildAnnotation(IdempotencyMode.TOKEN, "", TOKEN_HEADER, "");

            when(request.getHeader(TOKEN_HEADER)).thenReturn(SAMPLE_TOKEN);
            when(redissonClient.getBucket(KEY_PREFIX + "token:" + SAMPLE_TOKEN)).thenReturn(bucket);
            when(bucket.delete()).thenReturn(false);

            assertThrows(DomainException.class, () -> aspect.around(joinPoint, annotation));
        }
    }

    // ==================== 辅助类型 ====================

    @Nested
    @DisplayName("BUSINESS_KEY 模式")
    class BusinessKeyMode {

        @Test
        @DisplayName("shouldProceedOnFirstRequest — setIfAbsent 返回 true 时正常放行")
        @SuppressWarnings("unchecked")
        void shouldProceedOnFirstRequest() throws Throwable {
            String spelKey = "#orderNo";
            Idempotent annotation = buildAnnotation(IdempotencyMode.BUSINESS_KEY, spelKey, TOKEN_HEADER, "");

            when(joinPoint.getSignature()).thenReturn(methodSignature);
            when(methodSignature.getParameterNames()).thenReturn(new String[]{"orderNo"});
            when(joinPoint.getArgs()).thenReturn(new Object[]{"ORDER-001"});
            when(redissonClient.getBucket(KEY_PREFIX + "biz:ORDER-001")).thenReturn(bucket);
            when(bucket.setIfAbsent(eq("1"), any(Duration.class))).thenReturn(true);
            when(joinPoint.proceed()).thenReturn("created");

            Object result = aspect.around(joinPoint, annotation);

            assertEquals("created", result);
            verify(joinPoint).proceed();
        }

        @Test
        @DisplayName("shouldThrowOnDuplicateRequest — setIfAbsent 返回 false 时抛出 DomainException")
        @SuppressWarnings("unchecked")
        void shouldThrowOnDuplicateRequest() {
            String spelKey = "#orderNo";
            Idempotent annotation = buildAnnotation(IdempotencyMode.BUSINESS_KEY, spelKey, TOKEN_HEADER, "");

            when(joinPoint.getSignature()).thenReturn(methodSignature);
            when(methodSignature.getParameterNames()).thenReturn(new String[]{"orderNo"});
            when(joinPoint.getArgs()).thenReturn(new Object[]{"ORDER-001"});
            when(redissonClient.getBucket(KEY_PREFIX + "biz:ORDER-001")).thenReturn(bucket);
            when(bucket.setIfAbsent(eq("1"), any(Duration.class))).thenReturn(false);

            assertThrows(DomainException.class, () -> aspect.around(joinPoint, annotation));
        }

        @Test
        @DisplayName("shouldThrowWhenKeyEmpty — 无 SpEL key / keyExtractor / @IdempotencyKey 字段时抛出 DomainException")
        void shouldThrowWhenKeyEmpty() {
            // key 为空字符串，keyExtractor 为空，args 为空（无 @IdempotencyKey 字段可扫描）
            Idempotent annotation = buildAnnotation(IdempotencyMode.BUSINESS_KEY, "", TOKEN_HEADER, "");

            // resolveKeyByFieldAnnotation: args 为空 → 返回 "" → 触发异常
            when(joinPoint.getArgs()).thenReturn(new Object[]{});

            assertThrows(DomainException.class, () -> aspect.around(joinPoint, annotation));
        }
    }

    @Nested
    @DisplayName("RESULT_CACHE 模式")
    class ResultCacheMode {

        private final Idempotent annotation = buildAnnotation(IdempotencyMode.RESULT_CACHE, "", TOKEN_HEADER, "");
        private final java.util.Set<String> keys = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final AtomicReference<String> state = new AtomicReference<>();

        @SuppressWarnings("unchecked")
        private void prepare(boolean interrupt) throws Exception {
            when(request.getHeader(TOKEN_HEADER)).thenReturn(SAMPLE_TOKEN);
            when(request.getUserPrincipal()).thenReturn(() -> "alice");
            when(joinPoint.getSignature()).thenReturn(methodSignature);
            when(methodSignature.getMethod()).thenReturn(SampleService.class.getMethod("doWork"));
            when(joinPoint.getArgs()).thenReturn(new Object[]{"request"});
            when(redissonClient.getBucket(anyString(), eq(StringCodec.INSTANCE))).thenAnswer(call -> {
                keys.add(call.getArgument(0));
                return bucket;
            });
            when(bucket.setIfAbsent(anyString(), any(Duration.class)))
                    .thenAnswer(call -> state.compareAndSet(null, call.getArgument(0)));
            org.mockito.Mockito.lenient().when(bucket.get()).thenAnswer(call -> state.get());
            RScript script = mock(RScript.class, call -> {
                if (interrupt) {
                    throw new IllegalStateException("写回中断");
                }
                return state.compareAndSet(call.getArgument(4), call.getArgument(5)) ? 1L : 0L;
            });
            when(redissonClient.getScript(StringCodec.INSTANCE)).thenReturn(script);
        }

        @Test
        @DisplayName("并发首调仅放行一次，同主体超时重投及重启后回放，内容变化拒绝")
        void shouldReplayOnlyMatchingRequestWhenRestarted() throws Throwable {
            prepare(false);
            var started = new java.util.concurrent.CountDownLatch(1);
            var finish = new java.util.concurrent.CountDownLatch(1);
            when(joinPoint.proceed()).thenAnswer(call -> {
                started.countDown();
                finish.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return "computed";
            });
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var first = pool.submit(() -> {
                    try {
                        return aspect.around(joinPoint, annotation);
                    } catch (Throwable failure) {
                        throw new AssertionError(failure);
                    }
                });
                try {
                    org.junit.jupiter.api.Assertions.assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
                    assertThrows(ConflictException.class, () -> aspect.around(joinPoint, annotation));
                } finally {
                    finish.countDown();
                }
                assertEquals("computed", first.get());
            }
            var restarted = new IdempotencyAspect(redissonClient, properties,
                    new ServletIdempotencyTokenResolver(request), objectMapper, applicationContext);
            assertEquals("computed", restarted.around(joinPoint, annotation));
            when(joinPoint.getArgs()).thenReturn(new Object[]{"different"});
            assertThrows(ConflictException.class, () -> restarted.around(joinPoint, annotation));
            verify(joinPoint).proceed();
        }

        @Test
        @DisplayName("写回失败后保留处理中状态，重投不能重做业务")
        void shouldRejectRetryWhenWriteBackInterrupted() throws Throwable {
            prepare(true);
            when(joinPoint.proceed()).thenReturn("committed");
            assertThrows(ConflictException.class, () -> aspect.around(joinPoint, annotation));
            assertThrows(ConflictException.class, () -> aspect.around(joinPoint, annotation));
            verify(joinPoint).proceed();
        }

        @Test
        @DisplayName("主体或方法不同不能复用同一结果键")
        @SuppressWarnings("unchecked")
        void shouldIsolateResultsWhenPrincipalOrOperationChanges() throws Throwable {
            prepare(false);
            when(joinPoint.proceed()).thenReturn("ok");
            aspect.around(joinPoint, annotation);
            state.set(null);
            when(request.getUserPrincipal()).thenReturn(() -> "bob");
            aspect.around(joinPoint, annotation);
            state.set(null);
            when(methodSignature.getMethod()).thenReturn(Object.class.getMethod("toString"));
            aspect.around(joinPoint, annotation);
            assertEquals(3, keys.size());
            when(request.getUserPrincipal()).thenReturn(null);
            assertThrows(DomainException.class, () -> aspect.around(joinPoint, annotation));
        }

        @Test
        @DisplayName("shouldThrowWhenTokenMissing — 无 Token 时抛出 DomainException")
        void shouldThrowWhenTokenMissing() {
            Idempotent annotation = buildAnnotation(IdempotencyMode.RESULT_CACHE, "", TOKEN_HEADER, "");
            when(request.getHeader(TOKEN_HEADER)).thenReturn("");

            assertThrows(DomainException.class, () -> aspect.around(joinPoint, annotation));
        }

        @Test
        @DisplayName("结果损坏不能重新执行业务")
        void shouldRejectWhenCachedPayloadIsCorrupt() throws Throwable {
            prepare(false);
            when(joinPoint.proceed()).thenReturn("computed");
            assertEquals("computed", aspect.around(joinPoint, annotation));
            state.updateAndGet(value -> value.substring(0, value.lastIndexOf(':') + 1) + "{");
            assertThrows(ConflictException.class, () -> aspect.around(joinPoint, annotation));
            verify(joinPoint).proceed();
        }

        @Test
        @DisplayName("pending 租约使用 processingLeaseSeconds，完成后按 resultCacheSeconds 缓存")
        @SuppressWarnings("unchecked")
        void shouldUseSeparateLeaseAndResultCacheTtls() throws Throwable {
            properties.setProcessingLeaseSeconds(45);
            properties.setResultCacheSeconds(3600);
            when(request.getHeader(TOKEN_HEADER)).thenReturn(SAMPLE_TOKEN);
            when(request.getUserPrincipal()).thenReturn(() -> "alice");
            when(joinPoint.getSignature()).thenReturn(methodSignature);
            when(methodSignature.getMethod()).thenReturn(SampleService.class.getMethod("doWork"));
            when(joinPoint.getArgs()).thenReturn(new Object[]{"request"});
            when(redissonClient.getBucket(anyString(), eq(StringCodec.INSTANCE))).thenReturn(bucket);
            var capturedLease = new AtomicReference<Duration>();
            when(bucket.setIfAbsent(anyString(), any(Duration.class))).thenAnswer(call -> {
                capturedLease.set(call.getArgument(1));
                return state.compareAndSet(null, call.getArgument(0));
            });
            var capturedDoneTtl = new AtomicReference<String>();
            RScript script = mock(RScript.class, call -> {
                capturedDoneTtl.set(call.getArgument(6));
                return state.compareAndSet(call.getArgument(4), call.getArgument(5)) ? 1L : 0L;
            });
            when(redissonClient.getScript(StringCodec.INSTANCE)).thenReturn(script);
            when(joinPoint.proceed()).thenReturn("ok");

            assertEquals("ok", aspect.around(joinPoint, annotation));
            assertEquals(Duration.ofSeconds(45), capturedLease.get());
            assertEquals("3600", capturedDoneTtl.get());
        }

        @Test
        @DisplayName("过滤 ServletRequest/Principal 并规范化无序 Set/Map 参数后仍能正确命中回放")
        void shouldIgnoreFrameworkArgsAndCanonicalizeUnorderedCollections() throws Throwable {
            prepare(false);
            java.util.LinkedHashSet<String> firstSet = new java.util.LinkedHashSet<>(java.util.List.of("b", "a"));
            java.util.LinkedHashMap<String, Object> firstMap = new java.util.LinkedHashMap<>();
            firstMap.put("z", 1);
            firstMap.put("a", 2);
            when(joinPoint.getArgs()).thenReturn(new Object[]{
                    request, (java.security.Principal) () -> "alice", firstSet, firstMap});
            when(joinPoint.proceed()).thenReturn("normalized");

            assertEquals("normalized", aspect.around(joinPoint, annotation));

            java.util.LinkedHashSet<String> reorderedSet = new java.util.LinkedHashSet<>(java.util.List.of("a", "b"));
            java.util.LinkedHashMap<String, Object> reorderedMap = new java.util.LinkedHashMap<>();
            reorderedMap.put("a", 2);
            reorderedMap.put("z", 1);
            when(joinPoint.getArgs()).thenReturn(new Object[]{
                    mock(HttpServletRequest.class), (java.security.Principal) () -> "alice", reorderedSet, reorderedMap});

            assertEquals("normalized", aspect.around(joinPoint, annotation));
            verify(joinPoint).proceed();
        }

        @Test
        @DisplayName("ResponseEntity 响应可安全序列化并在重投时按原状态码、头与泛型体回放")
        void shouldRoundTripResponseEntityResult() throws Throwable {
            prepare(false);
            when(methodSignature.getMethod()).thenReturn(SampleService.class.getMethod("createEntity"));
            var expected = org.springframework.http.ResponseEntity.status(201)
                    .header("X-Trace", "t-1")
                    .body(new SamplePayload("item", 7));
            when(joinPoint.proceed()).thenReturn(expected);

            var first = (org.springframework.http.ResponseEntity<?>) aspect.around(joinPoint, annotation);
            var replayed = (org.springframework.http.ResponseEntity<?>) aspect.around(joinPoint, annotation);

            assertEquals(expected, first);
            assertEquals(201, replayed.getStatusCode().value());
            assertEquals("t-1", replayed.getHeaders().getFirst("X-Trace"));
            assertEquals(new SamplePayload("item", 7), replayed.getBody());
            verify(joinPoint).proceed();
        }
    }

    @Nested
    @DisplayName("@IdempotencyKey 字段扫描")
    class FieldAnnotationMode {

        @Test
        @DisplayName("shouldBuildKeyFromAnnotatedFields — 带注解字段正确拼接为业务键")
        @SuppressWarnings("unchecked")
        void shouldBuildKeyFromAnnotatedFields() throws Throwable {
            // key="" keyExtractor="" 触发字段扫描路径
            Idempotent annotation = buildAnnotation(IdempotencyMode.BUSINESS_KEY, "", TOKEN_HEADER, "");

            SampleRequest dto = new SampleRequest("ORD-999", 42L);

            when(joinPoint.getArgs()).thenReturn(new Object[]{dto});
            when(redissonClient.getBucket(anyString())).thenReturn(bucket);
            when(bucket.setIfAbsent(eq("1"), any(Duration.class))).thenReturn(true);
            when(joinPoint.proceed()).thenReturn("done");

            aspect.around(joinPoint, annotation);

            // 验证 redis key 包含字段值，格式：eagle:idempotency:biz:orderNo:ORD-999|userId:42
            verify(redissonClient).getBucket(KEY_PREFIX + "biz:orderNo:ORD-999|userId:42");
        }
    }
}
