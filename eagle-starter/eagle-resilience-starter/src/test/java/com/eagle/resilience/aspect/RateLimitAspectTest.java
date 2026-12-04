package com.eagle.resilience.aspect;

import com.eagle.resilience.annotation.RateLimit;
import com.eagle.resilience.annotation.RateLimitBehavior;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link RateLimitAspect} 单元测试。
 */
@DisplayName("RateLimitAspect 声明式限流切面")
class RateLimitAspectTest {

    private RateLimiterRegistry rateLimiterRegistry;
    private BulkheadRegistry bulkheadRegistry;
    private RateLimitAspect aspect;

    @BeforeEach
    void setUp() {
        rateLimiterRegistry = RateLimiterRegistry.ofDefaults();
        bulkheadRegistry = BulkheadRegistry.ofDefaults();
        aspect = new RateLimitAspect(rateLimiterRegistry, bulkheadRegistry);
    }

    @Test
    @DisplayName("方法级显式 resource：配额内放行，超出 QPS 抛出 RequestNotPermitted")
    void shouldAllowWithinQpsAndRejectWhenExceeded() throws Throwable {
        SampleController target = new SampleController();
        ProceedingJoinPoint joinPoint = mockJoinPoint(target, "explicitMethod");
        RateLimit annotation = SampleController.class.getMethod("explicitMethod").getAnnotation(RateLimit.class);
        when(joinPoint.proceed()).thenReturn("ok");

        assertThat(aspect.aroundMethod(joinPoint, annotation)).isEqualTo("ok");
        assertThatThrownBy(() -> aspect.aroundMethod(joinPoint, annotation))
                .isInstanceOf(RequestNotPermitted.class);
        assertThat(rateLimiterRegistry.find("custom-op")).isPresent();
    }

    @Test
    @DisplayName("方法级未指定 resource 时自动拼接 简单类名.方法名，并支持 QUEUEING 超时配置")
    void shouldBuildDefaultResourceNameAndQueueingConfig() throws Throwable {
        SampleController target = new SampleController();
        ProceedingJoinPoint joinPoint = mockJoinPoint(target, "defaultNamedQueueingMethod");
        RateLimit annotation = SampleController.class
                .getMethod("defaultNamedQueueingMethod")
                .getAnnotation(RateLimit.class);
        when(joinPoint.proceed()).thenReturn("queued");

        assertThat(aspect.aroundMethod(joinPoint, annotation)).isEqualTo("queued");
        assertThat(rateLimiterRegistry.find("SampleController.defaultNamedQueueingMethod"))
                .isPresent()
                .get()
                .satisfies(rl -> assertThat(rl.getRateLimiterConfig().getTimeoutDuration().toMillis())
                        .isEqualTo(50L));
    }

    @Test
    @DisplayName("配置 threads > 0 时启用 Bulkhead 并发限制，目标抛异常后也会释放许可")
    void shouldAcquireAndReleaseBulkheadEvenOnException() throws Throwable {
        SampleController target = new SampleController();
        ProceedingJoinPoint joinPoint = mockJoinPoint(target, "bulkheadMethod");
        RateLimit annotation = SampleController.class.getMethod("bulkheadMethod").getAnnotation(RateLimit.class);
        when(joinPoint.proceed()).thenThrow(new IllegalStateException("downstream failed"));

        assertThatThrownBy(() -> aspect.aroundMethod(joinPoint, annotation))
                .isInstanceOf(IllegalStateException.class);

        Bulkhead bulkhead = bulkheadRegistry.bulkhead("bulkhead-op");
        assertThat(bulkhead.getMetrics().getAvailableConcurrentCalls()).isEqualTo(1);

        // 手动占满 Bulkhead 后再次调用应抛 BulkheadFullException
        bulkhead.acquirePermission();
        assertThatThrownBy(() -> aspect.aroundMethod(joinPoint, annotation))
                .isInstanceOf(BulkheadFullException.class);
        bulkhead.onComplete();
    }

    @Test
    @DisplayName("类级注解按每个方法独立计量资源名")
    void shouldIsolateResourcesPerMethodForClassLevelAnnotation() throws Throwable {
        ClassLimitedService target = new ClassLimitedService();
        ProceedingJoinPoint jpA = mockJoinPoint(target, "methodA");
        ProceedingJoinPoint jpB = mockJoinPoint(target, "methodB");
        RateLimit classAnnotation = ClassLimitedService.class.getAnnotation(RateLimit.class);
        when(jpA.proceed()).thenReturn("A");
        when(jpB.proceed()).thenReturn("B");

        assertThat(aspect.aroundClass(jpA, classAnnotation)).isEqualTo("A");
        assertThat(aspect.aroundClass(jpB, classAnnotation)).isEqualTo("B");
        assertThat(rateLimiterRegistry.find("ClassLimitedService.methodA")).isPresent();
        assertThat(rateLimiterRegistry.find("ClassLimitedService.methodB")).isPresent();
    }

    @Test
    @DisplayName("Spring AOP 代理中方法级限流覆盖类级限流并仅计入方法资源")
    void shouldApplyOnlyMethodLimitWhenClassAndMethodAreAnnotated() {
        var factory = new AspectJProxyFactory(new ClassLimitedService());
        factory.addAspect(aspect);
        ClassLimitedService proxy = factory.getProxy();

        assertThat(proxy.methodA()).isEqualTo("A");
        assertThat(proxy.methodOverride()).isEqualTo("method");

        assertThat(rateLimiterRegistry.find("ClassLimitedService.methodA")).hasValueSatisfying(limiter ->
                assertThat(limiter.getRateLimiterConfig().getLimitForPeriod()).isEqualTo(1));
        assertThat(rateLimiterRegistry.find("method-quota")).hasValueSatisfying(limiter ->
                assertThat(limiter.getRateLimiterConfig().getLimitForPeriod()).isEqualTo(2));
        assertThat(rateLimiterRegistry.find("ClassLimitedService.methodOverride")).isEmpty();
        assertThat(rateLimiterRegistry.find("ignored-on-class")).isEmpty();
    }

    private static ProceedingJoinPoint mockJoinPoint(Object target, String methodName) throws NoSuchMethodException {
        Method method = target.getClass().getMethod(methodName);
        MethodSignature signature = mock(MethodSignature.class);
        when(signature.getMethod()).thenReturn(method);

        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getTarget()).thenReturn(target);
        when(joinPoint.getSignature()).thenReturn(signature);
        return joinPoint;
    }

    static class SampleController {

        @RateLimit(resource = "custom-op", qps = 1)
        public String explicitMethod() {
            return "ok";
        }

        @RateLimit(qps = 2, behavior = RateLimitBehavior.QUEUEING, maxQueueingTimeMs = 50)
        public String defaultNamedQueueingMethod() {
            return "queued";
        }

        @RateLimit(resource = "bulkhead-op", qps = 100, threads = 1)
        public String bulkheadMethod() {
            return "ok";
        }
    }

    @RateLimit(resource = "ignored-on-class", qps = 1)
    static class ClassLimitedService {

        public String methodA() {
            return "A";
        }

        public String methodB() {
            return "B";
        }

        @RateLimit(resource = "method-quota", qps = 2)
        public String methodOverride() {
            return "method";
        }
    }
}
