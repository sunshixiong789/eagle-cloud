package com.eagle.idempotency.aspect;

import com.eagle.idempotency.annotation.IdempotencyKey;
import com.eagle.idempotency.annotation.Idempotent;
import com.eagle.idempotency.extractor.IdempotencyKeyExtractor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("幂等业务键解析")
class IdempotencyBusinessKeyResolverTest {

    @Mock
    private ApplicationContext context;
    @Mock
    private ProceedingJoinPoint joinPoint;
    @Mock
    private MethodSignature signature;
    @Mock
    private Idempotent annotation;
    @Mock
    private IdempotencyKeyExtractor extractor;

    private IdempotencyBusinessKeyResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new IdempotencyBusinessKeyResolver(context);
    }

    @Test
    @DisplayName("配置自定义提取器时优先使用它生成的业务键")
    void shouldPreferCustomExtractorWhenConfigured() {
        when(annotation.keyExtractor()).thenReturn("requestKeyExtractor");
        lenient().when(annotation.key()).thenReturn("'spel-key'");
        when(context.getBean("requestKeyExtractor", IdempotencyKeyExtractor.class)).thenReturn(extractor);
        when(extractor.extract(joinPoint)).thenReturn("custom:42");

        assertThat(resolver.resolve(joinPoint, annotation)).isEqualTo("custom:42");
        verifyNoInteractions(joinPoint);
    }

    @Test
    @DisplayName("自定义提取器返回空白时保留结果交给切面校验")
    void shouldPreserveBlankKeyWhenCustomExtractorReturnsBlank() {
        when(annotation.keyExtractor()).thenReturn("requestKeyExtractor");
        when(context.getBean("requestKeyExtractor", IdempotencyKeyExtractor.class)).thenReturn(extractor);
        when(extractor.extract(joinPoint)).thenReturn(" ");

        assertThat(resolver.resolve(joinPoint, annotation)).isEqualTo(" ");
        verifyNoInteractions(joinPoint);
    }

    @Test
    @DisplayName("提取器名称错误时向调用方报告 Bean 缺失")
    void shouldExposeBeanLookupFailureWhenConfiguredExtractorIsAbsent() {
        var failure = new NoSuchBeanDefinitionException("missingExtractor");
        when(annotation.keyExtractor()).thenReturn("missingExtractor");
        when(context.getBean("missingExtractor", IdempotencyKeyExtractor.class)).thenThrow(failure);

        assertThatThrownBy(() -> resolver.resolve(joinPoint, annotation)).isSameAs(failure);
    }

    @Test
    @DisplayName("配置 SpEL 时优先解析命名参数与位置参数，跳过字段扫描")
    void shouldPreferExpressionWhenSpelCombinesNamedAndPositionalParameters() {
        when(annotation.key()).thenReturn("#request.id + ':' + #p1");
        when(joinPoint.getSignature()).thenReturn(signature);
        when(signature.getParameterNames()).thenReturn(new String[]{"request", "category"});
        when(joinPoint.getArgs()).thenReturn(new Object[]{new SampleRequest(), "A"});

        assertThat(resolver.resolve(joinPoint, annotation)).isEqualTo("42:A");
        verifyNoInteractions(context);
    }

    @Test
    @DisplayName("缺少参数名元数据时仍可用位置参数并将数字转换为键字符串")
    void shouldResolvePositionalExpressionWhenParameterNamesAreAbsent() {
        when(annotation.key()).thenReturn("#p0");
        when(joinPoint.getSignature()).thenReturn(signature);
        when(joinPoint.getArgs()).thenReturn(new Object[]{42L});

        assertThat(resolver.resolve(joinPoint, annotation)).isEqualTo("42");
    }

    @Test
    @DisplayName("SpEL 返回空值时返回空键")
    void shouldReturnEmptyKeyWhenExpressionEvaluatesToNull() {
        when(annotation.key()).thenReturn("#p0");
        when(joinPoint.getSignature()).thenReturn(signature);
        when(joinPoint.getArgs()).thenReturn(new Object[]{null});

        assertThat(resolver.resolve(joinPoint, annotation)).isEmpty();
    }

    @Test
    @DisplayName("字段扫描拼接子类自定义前缀和父类字段名，忽略未注解字段")
    void shouldCombineAnnotatedFieldsWhenFirstArgumentInheritsAKeyField() {
        when(annotation.keyExtractor()).thenReturn(" ");
        when(annotation.key()).thenReturn(" ");
        when(joinPoint.getArgs()).thenReturn(new Object[]{new SampleRequest()});

        assertThat(resolver.resolve(joinPoint, annotation)).isEqualTo("sample:42|tenant:7");
        verifyNoInteractions(context);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @DisplayName("没有调用参数时返回空键")
    void shouldReturnEmptyKeyWhenArgumentsAreAbsent(Object[] args) {
        when(joinPoint.getArgs()).thenReturn(args);

        assertThat(resolver.resolve(joinPoint, annotation)).isEmpty();
    }

    @Test
    @DisplayName("首个参数为空时不扫描后续参数的注解")
    void shouldReturnEmptyKeyWhenOnlyLaterArgumentsContainAnnotatedFields() {
        when(joinPoint.getArgs()).thenReturn(new Object[]{null, new SampleRequest()});

        assertThat(resolver.resolve(joinPoint, annotation)).isEmpty();
    }

    @Test
    @DisplayName("首个参数没有注解字段时返回空键")
    void shouldReturnEmptyKeyWhenFirstArgumentHasNoAnnotatedFields() {
        when(joinPoint.getArgs()).thenReturn(new Object[]{new Object()});

        assertThat(resolver.resolve(joinPoint, annotation)).isEmpty();
    }

    private static class BaseRequest {

        @IdempotencyKey
        private final long tenant = 7L;
    }

    private static class SampleRequest extends BaseRequest {

        @IdempotencyKey(prefix = "sample")
        private final long id = 42L;
        private final String label = "ignored";

        public long getId() {
            return id;
        }
    }
}
