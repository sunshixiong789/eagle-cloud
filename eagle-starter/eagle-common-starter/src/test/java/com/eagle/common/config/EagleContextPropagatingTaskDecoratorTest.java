package com.eagle.common.config;

import com.eagle.common.pressuretest.PressureTestContext;
import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link EagleContextPropagatingTaskDecorator} 与 {@link AsyncConfig} 上下文透传单元测试。
 */
@DisplayName("EagleContextPropagatingTaskDecorator")
class EagleContextPropagatingTaskDecoratorTest {

    private static final ThreadLocal<String> CUSTOM_TL = new ThreadLocal<>();

    @AfterEach
    void cleanUp() {
        MDC.clear();
        PressureTestContext.clear();
        CUSTOM_TL.remove();
    }

    @Test
    @DisplayName("跨异步线程透传 MDC、PressureTestContext 与 Micrometer ContextRegistry 并恢复工作线程原有状态")
    void shouldPropagateAndRestoreContexts() {
        ThreadLocalAccessor<String> accessor = new ThreadLocalAccessor<>() {
            @Override
            public Object key() {
                return "eagle.test.trace";
            }

            @Override
            public String getValue() {
                return CUSTOM_TL.get();
            }

            @Override
            public void setValue(String value) {
                CUSTOM_TL.set(value);
            }

            @Override
            public void setValue() {
                CUSTOM_TL.remove();
            }
        };
        ContextRegistry.getInstance().registerThreadLocalAccessor(accessor);

        try {
            EagleContextPropagatingTaskDecorator decorator = new EagleContextPropagatingTaskDecorator();

            MDC.put("requestId", "req-async-1");
            MDC.put("traceId", "trace-async-1");
            PressureTestContext.setGrayTag("canary");
            CUSTOM_TL.set("otel-span-ctx");

            Runnable decorated = decorator.decorate(() -> {
                assertThat(MDC.get("requestId")).isEqualTo("req-async-1");
                assertThat(MDC.get("traceId")).isEqualTo("trace-async-1");
                assertThat(PressureTestContext.getGrayTag()).isEqualTo("canary");
                assertThat(CUSTOM_TL.get()).isEqualTo("otel-span-ctx");
            });

            // 模拟池化工作线程本身带有旧上下文，验证执行后不串号也不丢失旧值
            MDC.clear();
            MDC.put("requestId", "worker-prev-req");
            PressureTestContext.setGrayTag("worker-prev-gray");
            CUSTOM_TL.set("worker-prev-tl");

            decorated.run();

            assertThat(MDC.get("requestId")).isEqualTo("worker-prev-req");
            assertThat(MDC.get("traceId")).isNull();
            assertThat(PressureTestContext.getGrayTag()).isEqualTo("worker-prev-gray");
            assertThat(CUSTOM_TL.get()).isEqualTo("worker-prev-tl");
        } finally {
            ContextRegistry.getInstance().removeThreadLocalAccessor("eagle.test.trace");
        }
    }

    @Test
    @DisplayName("AsyncConfig 平台线程池与虚拟线程模式均装配 TaskDecorator 并透传上下文")
    void shouldPropagateAcrossPlatformAndVirtualExecutors() throws Exception {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AsyncConfig.class));

        runner.withPropertyValues("spring.threads.virtual.enabled=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(TaskDecorator.class);
                    Executor executor = context.getBean("taskExecutor", Executor.class);
                    assertThat(executor).isInstanceOf(ThreadPoolTaskExecutor.class);
                    assertAsyncPropagation(executor, "gray-platform");
                });

        runner.withPropertyValues("spring.threads.virtual.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(TaskDecorator.class);
                    Executor executor = context.getBean("taskExecutor", Executor.class);
                    assertThat(executor).isInstanceOf(SimpleAsyncTaskExecutor.class);
                    assertAsyncPropagation(executor, "gray-virtual");
                });
    }

    private static void assertAsyncPropagation(Executor executor, String tag) throws Exception {
        MDC.put("requestId", "req-" + tag);
        PressureTestContext.setGrayTag(tag);
        try {
            AtomicReference<String> seenReq = new AtomicReference<>();
            AtomicReference<String> seenGray = new AtomicReference<>();
            CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
                seenReq.set(MDC.get("requestId"));
                seenGray.set(PressureTestContext.getGrayTag());
            }, executor);
            future.get(5, TimeUnit.SECONDS);

            assertThat(seenReq.get()).isEqualTo("req-" + tag);
            assertThat(seenGray.get()).isEqualTo(tag);
        } finally {
            MDC.clear();
            PressureTestContext.clear();
        }
    }
}
