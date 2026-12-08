package com.eagle.common.config;

import com.eagle.common.pressuretest.PressureTestContext;
import com.eagle.common.tenant.TenantContext;
import com.eagle.common.tenant.TenantContextHolder;
import io.micrometer.context.ContextSnapshotFactory;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;
import org.springframework.util.ClassUtils;

import java.util.Map;

/**
 * {@code @Async} 与异步执行器的全链路上下文透传装饰器。
 *
 * <p>在任务提交线程捕获以下上下文并在工作线程恢复，执行结束后还原工作线程原有状态，避免线程池复用污染：
 * <ul>
 *   <li>SLF4J MDC（含 {@code traceId} / {@code spanId} / {@code requestId} / {@code gray} / {@code tenantId} 等）</li>
 *   <li>{@link PressureTestContext} 灰度与压测标签（保障异步链路内下游 HTTP 调用继续命中灰度泳道）</li>
 *   <li>{@link TenantContextHolder} 多租户上下文（保障异步链路内 {@code tenantId} 与 {@code ignoreTenant} 精确隔离）</li>
 *   <li>若类路径存在 {@code io.micrometer:context-propagation}，同步捕获并恢复 Micrometer / OpenTelemetry 上下文</li>
 * </ul>
 */
public class EagleContextPropagatingTaskDecorator implements TaskDecorator {

    private static final boolean MICROMETER_CONTEXT_PRESENT = ClassUtils.isPresent(
            "io.micrometer.context.ContextSnapshotFactory",
            EagleContextPropagatingTaskDecorator.class.getClassLoader());

    @Override
    public Runnable decorate(Runnable runnable) {
        @Nullable Map<String, String> callerMdc = MDC.getCopyOfContextMap();
        @Nullable String callerGrayTag = PressureTestContext.getGrayTag();
        TenantContext callerTenant = TenantContextHolder.capture();

        Runnable threadLocalWrapped = () -> {
            @Nullable Map<String, String> previousMdc = MDC.getCopyOfContextMap();
            @Nullable String previousGrayTag = PressureTestContext.getGrayTag();
            TenantContext previousTenant = TenantContextHolder.capture();
            try {
                restoreMdc(callerMdc);
                PressureTestContext.setGrayTag(callerGrayTag);
                TenantContextHolder.restore(callerTenant);
                runnable.run();
            } finally {
                restoreMdc(previousMdc);
                PressureTestContext.setGrayTag(previousGrayTag);
                TenantContextHolder.restore(previousTenant);
            }
        };

        if (MICROMETER_CONTEXT_PRESENT) {
            return MicrometerContextBridge.wrap(threadLocalWrapped);
        }
        return threadLocalWrapped;
    }

    private static void restoreMdc(@Nullable Map<String, String> contextMap) {
        if (contextMap == null || contextMap.isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(contextMap);
        }
    }

    /**
     * 延迟引用 {@code ContextSnapshotFactory}，确保运行期未引入 {@code micrometer-context-propagation} 时不触发类加载异常。
     */
    private static final class MicrometerContextBridge {

        private static final ContextSnapshotFactory SNAPSHOT_FACTORY = ContextSnapshotFactory.builder().build();

        private static Runnable wrap(Runnable task) {
            return SNAPSHOT_FACTORY.captureAll().wrap(task);
        }
    }
}
