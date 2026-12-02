package com.eagle.idempotency.aspect;

import com.eagle.idempotency.annotation.IdempotencyKey;
import com.eagle.idempotency.annotation.Idempotent;
import com.eagle.idempotency.extractor.IdempotencyKeyExtractor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.context.ApplicationContext;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.util.StringUtils;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * 业务键幂等模式的键解析器（按优先级：自定义 {@link IdempotencyKeyExtractor} > SpEL > {@link IdempotencyKey} 字段扫描）。
 *
 * @author sunshixiong
 */
@Slf4j
@RequiredArgsConstructor
class IdempotencyBusinessKeyResolver {

    private static final ExpressionParser PARSER = new SpelExpressionParser();

    private final ApplicationContext applicationContext;

    String resolve(ProceedingJoinPoint joinPoint, Idempotent idempotent) {
        String extractorBeanName = idempotent.keyExtractor();
        if (StringUtils.hasText(extractorBeanName)) {
            return resolveByExtractor(joinPoint, extractorBeanName);
        }

        String keyExpression = idempotent.key();
        if (StringUtils.hasText(keyExpression)) {
            return resolveBySpel(joinPoint, keyExpression);
        }

        return resolveByFieldAnnotation(joinPoint);
    }

    private String resolveByExtractor(ProceedingJoinPoint joinPoint, String extractorBeanName) {
        IdempotencyKeyExtractor extractor = applicationContext.getBean(
                extractorBeanName, IdempotencyKeyExtractor.class);
        String key = extractor.extract(joinPoint);
        if (!StringUtils.hasText(key)) {
            log.warn("IdempotencyKeyExtractor '{}' returned empty key", extractorBeanName);
        }
        return key;
    }

    private String resolveBySpel(ProceedingJoinPoint joinPoint, String keyExpression) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        String[] paramNames = signature.getParameterNames();
        Object[] args = joinPoint.getArgs();

        EvaluationContext context = new StandardEvaluationContext();
        if (paramNames != null) {
            for (int i = 0; i < paramNames.length; i++) {
                context.setVariable(paramNames[i], args[i]);
            }
        }
        for (int i = 0; i < args.length; i++) {
            context.setVariable("p" + i, args[i]);
        }

        Object result = PARSER.parseExpression(keyExpression).getValue(context);
        return result != null ? result.toString() : "";
    }

    private String resolveByFieldAnnotation(ProceedingJoinPoint joinPoint) {
        Object[] args = joinPoint.getArgs();
        if (args == null || args.length == 0 || args[0] == null) {
            return "";
        }

        Object firstArg = args[0];
        Class<?> argClass = firstArg.getClass();
        List<String> keyParts = new ArrayList<>();

        Class<?> current = argClass;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                IdempotencyKey keyAnnotation = field.getAnnotation(IdempotencyKey.class);
                if (keyAnnotation == null) {
                    continue;
                }
                field.setAccessible(true);
                try {
                    Object value = field.get(firstArg);
                    String prefix = StringUtils.hasText(keyAnnotation.prefix())
                            ? keyAnnotation.prefix()
                            : field.getName();
                    keyParts.add(prefix + ":" + value);
                } catch (IllegalAccessException ex) {
                    log.warn("Cannot access field '{}' on '{}' for idempotency key extraction",
                            field.getName(), argClass.getSimpleName());
                }
            }
            current = current.getSuperclass();
        }

        if (keyParts.isEmpty()) {
            log.debug("No @IdempotencyKey fields found on {}", argClass.getSimpleName());
            return "";
        }

        return String.join("|", keyParts);
    }
}
