package com.eagle.common.tenant;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.util.ClassUtils;

/**
 * 多租户内核自动配置。
 *
 * <p>绑定 {@link TenantProperties} 并刷新 {@link TenantRuntime}，同时在类路径存在
 * {@code io.micrometer.context.ContextRegistry} 时注册 {@link ThreadLocalAccessor}，
 * 保障 Micrometer/OpenTelemetry 上下文传播链路的租户透传。
 */
@AutoConfiguration
@EnableConfigurationProperties(TenantProperties.class)
public class EagleTenantAutoConfiguration {

    /**
     * 注册至 Micrometer {@link ContextRegistry} 的租户上下文访问器键名。
     */
    public static final String THREAD_LOCAL_ACCESSOR_KEY = "eagle.tenant.context";

    private static final boolean MICROMETER_CONTEXT_PRESENT = ClassUtils.isPresent(
            "io.micrometer.context.ContextRegistry",
            EagleTenantAutoConfiguration.class.getClassLoader());

    public EagleTenantAutoConfiguration(TenantProperties properties) {
        TenantRuntime.configure(properties);
        if (MICROMETER_CONTEXT_PRESENT) {
            MicrometerTenantContextBridge.register();
        }
    }

    /**
     * 延迟引用 Micrometer {@code ContextRegistry}，避免未引入 {@code micrometer-context-propagation} 时类加载失败。
     */
    private static final class MicrometerTenantContextBridge {

        private static void register() {
            ContextRegistry.getInstance().registerThreadLocalAccessor(new TenantContextThreadLocalAccessor());
        }

        private static final class TenantContextThreadLocalAccessor implements ThreadLocalAccessor<TenantContext> {

            @Override
            public Object key() {
                return THREAD_LOCAL_ACCESSOR_KEY;
            }

            @Override
            public @Nullable TenantContext getValue() {
                TenantContext snapshot = TenantContextHolder.capture();
                if (snapshot.tenantId() == null && !snapshot.ignoreTenant()) {
                    return null;
                }
                return snapshot;
            }

            @Override
            public void setValue(TenantContext value) {
                TenantContextHolder.restore(value);
            }

            @Override
            public void setValue() {
                TenantContextHolder.clear();
            }
        }
    }
}
