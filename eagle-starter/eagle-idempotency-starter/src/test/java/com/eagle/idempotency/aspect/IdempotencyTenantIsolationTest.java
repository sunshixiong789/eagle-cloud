package com.eagle.idempotency.aspect;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.idempotency.annotation.IdempotencyMode;
import com.eagle.idempotency.annotation.Idempotent;
import com.eagle.idempotency.controller.IdempotencyTokenController;
import com.eagle.idempotency.properties.IdempotencyProperties;
import com.eagle.idempotency.support.ServletIdempotencyTokenResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.quality.Strictness;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

@ExtendWith(MockitoExtension.class)
@DisplayName("幂等组件多租户 Key 隔离")
class IdempotencyTenantIsolationTest {

    private static final String KEY_PREFIX = "eagle:idempotency:";
    private static final String TOKEN_HEADER = "X-Idempotency-Token";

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

    private IdempotencyProperties properties;
    private IdempotencyAspect aspect;
    private IdempotencyTokenController controller;

    @BeforeEach
    void setUp() {
        properties = new IdempotencyProperties();
        properties.setKeyPrefix(KEY_PREFIX);
        properties.setTokenExpireSeconds(300);
        properties.setResultCacheSeconds(86400);
        aspect = new IdempotencyAspect(
                redissonClient,
                properties,
                new ServletIdempotencyTokenResolver(request),
                new ObjectMapper(),
                applicationContext);
        controller = new IdempotencyTokenController(redissonClient, properties);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    private static void enableMultiTenancy() {
        TenantProperties tenantProperties = new TenantProperties();
        tenantProperties.setEnabled(true);
        TenantRuntime.configureForTest(tenantProperties);
    }

    private static void disableMultiTenancy() {
        TenantProperties tenantProperties = new TenantProperties();
        tenantProperties.setEnabled(false);
        TenantRuntime.configureForTest(tenantProperties);
    }

    private static Idempotent buildAnnotation(IdempotencyMode mode, String key) {
        Idempotent annotation = mock(Idempotent.class, withSettings().strictness(Strictness.LENIENT));
        when(annotation.mode()).thenReturn(mode);
        when(annotation.key()).thenReturn(key);
        when(annotation.tokenHeader()).thenReturn(TOKEN_HEADER);
        when(annotation.keyExtractor()).thenReturn("");
        return annotation;
    }

    @Test
    @DisplayName("enabled=true 且绑定 t1 时，TokenController 与 Aspect 均读写 t:t1:token/biz/result 前缀")
    @SuppressWarnings("unchecked")
    void shouldIsolateRedisKeysByTenantWhenEnabled() throws Throwable {
        enableMultiTenancy();
        TenantContextHolder.setTenantId("t1");

        String[] capturedTokenKey = {null};
        when(redissonClient.<String>getBucket(anyString())).thenAnswer(inv -> {
            capturedTokenKey[0] = inv.getArgument(0);
            return bucket;
        });

        String token = controller.generateToken();
        assertThat(capturedTokenKey[0]).isEqualTo(KEY_PREFIX + "t:t1:token:" + token);

        when(request.getHeader(TOKEN_HEADER)).thenReturn(token);
        when(redissonClient.<String>getBucket(KEY_PREFIX + "t:t1:token:" + token)).thenReturn(bucket);
        when(bucket.delete()).thenReturn(true);
        when(joinPoint.proceed()).thenReturn("ok");

        Object tokenResult = aspect.around(joinPoint, buildAnnotation(IdempotencyMode.TOKEN, ""));
        assertThat(tokenResult).isEqualTo("ok");
        verify(redissonClient, times(2)).getBucket(KEY_PREFIX + "t:t1:token:" + token);

        when(joinPoint.getSignature()).thenReturn(methodSignature);
        when(methodSignature.getParameterNames()).thenReturn(new String[]{"orderNo"});
        when(joinPoint.getArgs()).thenReturn(new Object[]{"ORD-1"});
        when(redissonClient.getBucket(KEY_PREFIX + "t:t1:biz:ORD-1")).thenReturn(bucket);
        when(bucket.setIfAbsent(eq("1"), any(Duration.class))).thenReturn(true);

        aspect.around(joinPoint, buildAnnotation(IdempotencyMode.BUSINESS_KEY, "#orderNo"));
        verify(redissonClient).getBucket(KEY_PREFIX + "t:t1:biz:ORD-1");
    }

    @Test
    @DisplayName("enabled=true 且绑定 t1 时，RESULT_CACHE 模式按租户隔离单键状态")
    @SuppressWarnings("unchecked")
    void shouldIsolateResultCacheKeysByTenantWhenEnabled() throws Throwable {
        enableMultiTenancy();
        TenantContextHolder.setTenantId("t1");

        String token = "res-token-1";
        when(request.getHeader(TOKEN_HEADER)).thenReturn(token);
        when(request.getUserPrincipal()).thenReturn(() -> "test");
        when(joinPoint.getSignature()).thenReturn(methodSignature);
        when(methodSignature.getMethod()).thenReturn(Object.class.getMethod("toString"));
        when(redissonClient.getBucket(anyString(), eq(org.redisson.client.codec.StringCodec.INSTANCE)))
                .thenReturn(bucket);
        var annotation = buildAnnotation(IdempotencyMode.RESULT_CACHE, "");
        org.junit.jupiter.api.Assertions.assertThrows(com.eagle.common.exception.ConflictException.class,
                () -> aspect.around(joinPoint, annotation));
        verify(redissonClient).getBucket(org.mockito.ArgumentMatchers.startsWith(KEY_PREFIX + "t:t1:result-v2:"),
                eq(org.redisson.client.codec.StringCodec.INSTANCE));
    }

    @Test
    @DisplayName("enabled=true 且未绑定租户时使用 UNBOUND 哨兵隔离")
    @SuppressWarnings("unchecked")
    void shouldUseUnboundSentinelWhenEnabledAndUnbound() throws Throwable {
        enableMultiTenancy();
        TenantContextHolder.clear();

        when(joinPoint.getSignature()).thenReturn(methodSignature);
        when(methodSignature.getParameterNames()).thenReturn(new String[]{"orderNo"});
        when(joinPoint.getArgs()).thenReturn(new Object[]{"ORD-2"});
        when(redissonClient.getBucket(KEY_PREFIX + "t:__UNBOUND__:biz:ORD-2")).thenReturn(bucket);
        when(bucket.setIfAbsent(eq("1"), any(Duration.class))).thenReturn(true);
        when(joinPoint.proceed()).thenReturn("ok");

        aspect.around(joinPoint, buildAnnotation(IdempotencyMode.BUSINESS_KEY, "#orderNo"));

        verify(redissonClient).getBucket(KEY_PREFIX + "t:__UNBOUND__:biz:ORD-2");
    }

    @Test
    @DisplayName("enabled=false 时保持原始 eagle:idempotency:token:... 前缀")
    @SuppressWarnings("unchecked")
    void shouldKeepLegacyKeyPrefixWhenDisabled() throws Throwable {
        disableMultiTenancy();
        TenantContextHolder.setTenantId("t1");

        String[] capturedTokenKey = {null};
        when(redissonClient.<String>getBucket(anyString())).thenAnswer(inv -> {
            capturedTokenKey[0] = inv.getArgument(0);
            return bucket;
        });

        String token = controller.generateToken();
        assertThat(capturedTokenKey[0]).isEqualTo(KEY_PREFIX + "token:" + token);

        when(request.getHeader(TOKEN_HEADER)).thenReturn(token);
        when(redissonClient.<String>getBucket(KEY_PREFIX + "token:" + token)).thenReturn(bucket);
        when(bucket.delete()).thenReturn(true);
        when(joinPoint.proceed()).thenReturn("ok");

        aspect.around(joinPoint, buildAnnotation(IdempotencyMode.TOKEN, ""));
        verify(redissonClient, times(2)).getBucket(KEY_PREFIX + "token:" + token);
    }

    @Test
    @DisplayName("enabled=true 且 ignoreTenant=true 时跳过租户前缀")
    @SuppressWarnings("unchecked")
    void shouldSkipTenantPrefixWhenIgnoringTenant() throws Throwable {
        enableMultiTenancy();
        TenantContextHolder.setTenantId("t1");

        when(joinPoint.getSignature()).thenReturn(methodSignature);
        when(methodSignature.getParameterNames()).thenReturn(new String[]{"orderNo"});
        when(joinPoint.getArgs()).thenReturn(new Object[]{"ORD-3"});
        when(redissonClient.getBucket(KEY_PREFIX + "biz:ORD-3")).thenReturn(bucket);
        when(bucket.setIfAbsent(eq("1"), any(Duration.class))).thenReturn(true);
        when(joinPoint.proceed()).thenReturn("ok");

        TenantContextHolder.runIgnoringTenant(() -> {
            try {
                aspect.around(joinPoint, buildAnnotation(IdempotencyMode.BUSINESS_KEY, "#orderNo"));
            } catch (Throwable ex) {
                throw new RuntimeException(ex);
            }
        });

        verify(redissonClient).getBucket(KEY_PREFIX + "biz:ORD-3");
    }
}
