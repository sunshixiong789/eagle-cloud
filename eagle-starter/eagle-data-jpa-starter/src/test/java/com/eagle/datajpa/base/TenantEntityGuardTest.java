package com.eagle.datajpa.base;

import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.datajpa.tenant.EagleTenantIdentifierResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TenantEntityGuard 与 EagleTenantIdentifierResolver 边界测试")
class TenantEntityGuardTest {

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("enabled=false 时保留已有 tenantId，否则回落到 defaultTenantId")
    void shouldHandleDisabledMode() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(false);
        props.setDefaultTenantId("0");
        TenantRuntime.configureForTest(props);

        assertThat(TenantEntityGuard.resolveOrValidateTenantId(null)).isEqualTo("0");
        assertThat(TenantEntityGuard.resolveOrValidateTenantId("t1")).isEqualTo("t1");
    }

    @Test
    @DisplayName("enabled=true 时拒绝缺失上下文、忽略租户或非法保留 tenantId")
    void shouldRejectInvalidOrMissingTenantWhenEnabled() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        assertThatThrownBy(() -> TenantEntityGuard.resolveOrValidateTenantId(null))
                .isInstanceOf(ForbiddenException.class)
                .satisfies(ex -> assertThat(((ForbiddenException) ex).getErrorCode())
                        .isEqualTo(TenantContextErrorCode.TENANT_CONTEXT_MISSING));

        TenantContextHolder.runAsTenant("t1", () -> {
            assertThat(TenantEntityGuard.resolveOrValidateTenantId(null)).isEqualTo("t1");
            assertThat(TenantEntityGuard.resolveOrValidateTenantId("t1")).isEqualTo("t1");

            for (String invalid : new String[]{
                    "", "  ", TenantContextHolder.UNBOUND_TENANT_ID, TenantContextHolder.ROOT_TENANT_ID
            }) {
                assertThatThrownBy(() -> TenantEntityGuard.resolveOrValidateTenantId(invalid))
                        .isInstanceOf(ForbiddenException.class)
                        .satisfies(ex -> assertThat(((ForbiddenException) ex).getErrorCode())
                                .isEqualTo(TenantContextErrorCode.TENANT_CONTEXT_MISSING));
            }
        });

        TenantContextHolder.runAsTenant("t1", () ->
                TenantContextHolder.runIgnoringTenant(() ->
                        assertThatThrownBy(() -> TenantEntityGuard.resolveOrValidateTenantId("t1"))
                                .isInstanceOf(ForbiddenException.class)));
    }

    @Test
    @DisplayName("EagleTenantIdentifierResolver 正确校验现有会话与 ROOT 标识")
    void shouldValidateExistingSessionsAndRootIdentifier() {
        EagleTenantIdentifierResolver resolver = new EagleTenantIdentifierResolver();
        assertThat(resolver.validateExistingCurrentSessions()).isTrue();
        assertThat(resolver.isRoot(TenantContextHolder.ROOT_TENANT_ID)).isTrue();
        assertThat(resolver.isRoot("t1")).isFalse();
        assertThat(resolver.isRoot(TenantContextHolder.UNBOUND_TENANT_ID)).isFalse();
    }
}
