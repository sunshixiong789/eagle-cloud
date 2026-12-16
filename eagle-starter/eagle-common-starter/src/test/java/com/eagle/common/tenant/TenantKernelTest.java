package com.eagle.common.tenant;

import com.eagle.common.config.EagleContextPropagatingTaskDecorator;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.event.BaseEvent;
import com.eagle.common.exception.DomainException;
import io.micrometer.context.ContextRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 多租户内核、用户/事件模型扩展与异步透传单元测试。
 */
@DisplayName("TenantKernelTest")
class TenantKernelTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
        MDC.clear();
    }

    @Test
    @DisplayName("拒绝非法或保留字租户 ID 并放行合法 ID")
    void shouldRejectInvalidOrReservedTenantIds() {
        assertThat(TenantIdValidator.validate("acme_01")).isEqualTo("acme_01");
        assertThat(TenantIdValidator.validate("0")).isEqualTo("0");
        assertThat(TenantIdValidator.validateNullable(null)).isNull();
        assertThat(TenantIdValidator.validateNullable("tenant-A1")).isEqualTo("tenant-A1");
        assertThat(TenantIdValidator.isValid("acme_01")).isTrue();

        String overLimit = "a".repeat(65);
        List<String> invalidIds = List.of(
                "../etc",
                "a:b",
                TenantContextHolder.ROOT_TENANT_ID,
                TenantContextHolder.UNBOUND_TENANT_ID,
                "",
                "   ",
                overLimit
        );

        for (String invalidId : invalidIds) {
            assertThat(TenantIdValidator.isValid(invalidId)).isFalse();
            assertThatThrownBy(() -> TenantIdValidator.validate(invalidId))
                    .isInstanceOf(DomainException.class)
                    .satisfies(ex -> assertThat(((DomainException) ex).getErrorCode())
                            .isEqualTo(TenantContextErrorCode.TENANT_ID_INVALID));
        }
    }

    @Test
    @DisplayName("隔离并精确恢复嵌套租户上下文与 MDC")
    void shouldIsolateAndRestoreNestedTenantContexts() {
        assertThat(TenantContextHolder.getTenantId()).isNull();
        assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
        assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isNull();

        TenantContextHolder.runAsTenant("t1", () -> {
            assertThat(TenantContextHolder.getTenantId()).isEqualTo("t1");
            assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
            assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isEqualTo("t1");

            String innerResult = TenantContextHolder.runAsTenant("t2", () -> {
                assertThat(TenantContextHolder.getTenantId()).isEqualTo("t2");
                assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
                assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isEqualTo("t2");
                return "ok-t2";
            });
            assertThat(innerResult).isEqualTo("ok-t2");
            assertThat(TenantContextHolder.getTenantId()).isEqualTo("t1");
            assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
            assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isEqualTo("t1");

            TenantContextHolder.runIgnoringTenant(() -> {
                assertThat(TenantContextHolder.isIgnoreTenant()).isTrue();
                assertThat(TenantContextHolder.getTenantId()).isEqualTo("t1");
                assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isEqualTo("t1");
            });

            assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
            assertThat(TenantContextHolder.getTenantId()).isEqualTo("t1");
            assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isEqualTo("t1");
        });

        assertThat(TenantContextHolder.getTenantId()).isNull();
        assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
        assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isNull();
    }

    @Test
    @DisplayName("异步装饰器跨线程透传 tenantId 与 ignoreTenant 并还原工作线程原有状态")
    void shouldPropagateTenantContextAcrossAsyncDecorator() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        EagleContextPropagatingTaskDecorator decorator = new EagleContextPropagatingTaskDecorator();

        TenantContextHolder.setTenantId("t1");
        TenantContextHolder.runIgnoringTenant(() -> {
            Runnable decorated = decorator.decorate(() -> {
                assertThat(TenantContextHolder.getTenantId()).isEqualTo("t1");
                assertThat(TenantContextHolder.isIgnoreTenant()).isTrue();
                assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isEqualTo("t1");
            });

            // 模拟工作线程原有上下文为 t-old 且未忽略租户
            TenantContextHolder.clear();
            TenantContextHolder.setTenantId("t-old");
            assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();

            decorated.run();

            assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-old");
            assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
            assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isEqualTo("t-old");
        });
    }

    @Test
    @DisplayName("BaseEvent 在多租户关闭时不捕获且序列化省略 tenantId，开启时自动捕获并输出")
    void shouldRespectDisabledModeInBaseEventAndKeepJsonOmitted() {
        TenantContextHolder.setTenantId("t1");

        TestEvent disabledEvent = new TestEvent("payload-1");
        assertThat(disabledEvent.getTenantId()).isNull();
        String disabledJson = objectMapper.writeValueAsString(disabledEvent);
        assertThat(disabledJson).doesNotContain("tenantId");

        TenantProperties enabledProps = new TenantProperties();
        enabledProps.setEnabled(true);
        TenantRuntime.configureForTest(enabledProps);

        TestEvent enabledEvent = new TestEvent("payload-2");
        assertThat(enabledEvent.getTenantId()).isEqualTo("t1");
        String enabledJson = objectMapper.writeValueAsString(enabledEvent);
        assertThat(enabledJson).contains("\"tenantId\":\"t1\"");
    }

    @Test
    @DisplayName("暴露默认配置属性、自动装配并保持 EagleUser 旧构造器兼容性")
    void shouldExposeDefaultPropertiesAndPreserveLegacyEagleUserConstructors() {
        TenantProperties defaults = new TenantProperties();
        assertThat(defaults.isEnabled()).isFalse();
        assertThat(defaults.getDefaultTenantId()).isEqualTo("0");
        assertThat(defaults.getHeaderName()).isEqualTo("X-Tenant-Id");
        assertThat(defaults.isAllowHeaderOverrideForSuperAdmin()).isTrue();
        assertThat(defaults.getGlobalCacheNames())
                .containsExactlyInAnyOrder("dict", "sys:dict", "dict:type", "auth:blacklist", "DICT_TYPE", "DICT_TYPES");

        assertThat(TenantRuntime.isEnabled()).isFalse();
        assertThat(TenantRuntime.getDefaultTenantId()).isEqualTo("0");
        assertThat(TenantRuntime.getHeaderName()).isEqualTo("X-Tenant-Id");
        assertThat(TenantRuntime.isAllowHeaderOverrideForSuperAdmin()).isTrue();
        assertThat(TenantRuntime.isGlobalCache("dict")).isTrue();
        assertThat(TenantRuntime.isGlobalCache("orders")).isFalse();
        assertThat(SecurityConstants.DETAILS_TENANT_ID).isEqualTo("tenant_id");

        EagleUser legacy7 = new EagleUser(1L, "alice", "pwd", "Alice", "13800000000", null, List.of());
        assertThat(legacy7.getTenantId()).isNull();

        EagleUser legacy11 = new EagleUser(1L, "alice", "pwd", "Alice", null, null,
                true, true, true, true, List.of());
        assertThat(legacy11.getTenantId()).isNull();

        EagleUser tenant8 = new EagleUser(1L, "alice", "pwd", "Alice", null, null, List.of(), "t1");
        assertThat(tenant8.getTenantId()).isEqualTo("t1");

        EagleUser tenant12 = new EagleUser(1L, "alice", "pwd", "Alice", null, null,
                true, true, true, true, List.of(), "t2");
        assertThat(tenant12.getTenantId()).isEqualTo("t2");

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(EagleTenantAutoConfiguration.class))
                .withPropertyValues(
                        "eagle.tenant.enabled=true",
                        "eagle.tenant.default-tenant-id=100",
                        "eagle.tenant.header-name=X-Custom-Tenant",
                        "eagle.tenant.allow-header-override-for-super-admin=false",
                        "eagle.tenant.global-cache-names=dict,custom:cache"
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(TenantProperties.class);
                    assertThat(TenantRuntime.isEnabled()).isTrue();
                    assertThat(TenantRuntime.getDefaultTenantId()).isEqualTo("100");
                    assertThat(TenantRuntime.getHeaderName()).isEqualTo("X-Custom-Tenant");
                    assertThat(TenantRuntime.isAllowHeaderOverrideForSuperAdmin()).isFalse();
                    assertThat(TenantRuntime.isGlobalCache("custom:cache")).isTrue();
                    assertThat(TenantRuntime.isGlobalCache("auth:blacklist")).isFalse();
                    assertThat(ContextRegistry.getInstance().getThreadLocalAccessors())
                            .anyMatch(accessor -> EagleTenantAutoConfiguration.THREAD_LOCAL_ACCESSOR_KEY
                                    .equals(accessor.key()));
                });
    }

    static final class TestEvent extends BaseEvent {

        private final String payload;

        TestEvent(String payload) {
            this.payload = payload;
        }

        public String getPayload() {
            return payload;
        }
    }
}
