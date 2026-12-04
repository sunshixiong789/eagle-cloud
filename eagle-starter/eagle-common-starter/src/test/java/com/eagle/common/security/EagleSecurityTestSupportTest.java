package com.eagle.common.security;

import com.eagle.common.dto.EagleUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link EagleSecurityTestSupport} 单元测试。
 */
@DisplayName("EagleSecurityTestSupport 安全上下文测试助手")
class EagleSecurityTestSupportTest {

    @AfterEach
    void tearDown() {
        EagleSecurityTestSupport.clear();
    }

    @Test
    @DisplayName("user 自动补齐 ROLE_ 前缀并保留 SCOPE_ 前缀")
    void shouldNormalizeRolesAndScopes() {
        EagleUser user = EagleSecurityTestSupport.user(1001L, "alice", "admin", "ROLE_auditor", "SCOPE_internal");
        assertThat(user.getId()).isEqualTo(1001L);
        assertThat(user.getUsername()).isEqualTo("alice");
        assertThat(user.getAuthorities())
                .extracting("authority")
                .containsExactlyInAnyOrder("ROLE_admin", "ROLE_auditor", "SCOPE_internal");
    }

    @Test
    @DisplayName("runAs / callAs 切换当前用户并在正常及异常结束时恢复原上下文")
    void shouldSwitchAndRestoreSecurityContext() {
        EagleUser original = EagleSecurityTestSupport.user(1L, "origin", "user");
        EagleUser temp = EagleSecurityTestSupport.user(2L, "temp", "admin");
        EagleSecurityTestSupport.setCurrentUser(original);

        String value = EagleSecurityTestSupport.callAs(temp, () -> {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            assertThat(auth).isNotNull();
            assertThat(auth.getPrincipal()).isEqualTo(temp);
            return "ok";
        });
        assertThat(value).isEqualTo("ok");
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo(original);

        assertThatThrownBy(() -> EagleSecurityTestSupport.runAs(temp, () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo(original);
    }
}
