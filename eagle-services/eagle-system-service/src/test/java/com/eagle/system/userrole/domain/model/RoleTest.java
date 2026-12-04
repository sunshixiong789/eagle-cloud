package com.eagle.system.userrole.domain.model;

import com.eagle.common.exception.DomainException;
import com.eagle.system.userrole.domain.model.enums.DataScope;
import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import com.eagle.system.userrole.domain.model.enums.RoleType;
import com.eagle.system.userrole.domain.model.enums.SystemErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoleTest {

    @Nested
    @DisplayName("create")
    class Create {

        @Test
        @DisplayName("应创建业务角色")
        void shouldCreateBusinessRole() {
            Role role = Role.create("管理员", "admin", "管理员角色", 10);

            assertEquals("管理员", role.getRoleName());
            assertEquals("admin", role.getRoleCode());
            assertEquals("管理员角色", role.getRoleDesc());
            assertEquals(10, role.getSortOrder());
            assertEquals(RoleType.BUSINESS, role.getRoleType());
            assertEquals(DataScope.SELF, role.getDataScope());
            assertEquals(RoleStatus.NORMAL, role.getStatus());
            assertTrue(role.isActive());
            assertFalse(role.isSystemRole());
        }
    }

    @Nested
    @DisplayName("createSystemRole")
    class CreateSystemRole {

        @Test
        @DisplayName("应创建System角色")
        void shouldCreateSystemRole() {
            Role role = Role.createSystemRole("超级管理员", "super_admin", "系统内置", 1, DataScope.ALL);
            assertEquals(RoleType.SYSTEM, role.getRoleType());
            assertEquals(DataScope.ALL, role.getDataScope());
            assertTrue(role.isSystemRole());
        }
    }

    @Nested
    @DisplayName("updateInfo")
    class UpdateInfo {

        @Test
        @DisplayName("应更新非null字段")
        void shouldUpdateNonNullFields() {
            Role role = Role.create("旧名", "code", "旧描述", 1);
            role.updateInfo("新名", null, 99);
            assertEquals("新名", role.getRoleName());
            assertEquals("旧描述", role.getRoleDesc());
            assertEquals(99, role.getSortOrder());
        }

        @Test
        @DisplayName("系统内置角色拒绝更新信息")
        void shouldRejectSystemRoleUpdate() {
            Role role = Role.createSystemRole("超级管理员", "super_admin", "系统内置", 1, DataScope.ALL);
            DomainException ex = assertThrows(DomainException.class,
                    () -> role.updateInfo("新名", null, null));
            assertEquals(SystemErrorCode.ROLE_SYSTEM_PROTECTED, ex.getErrorCode());
        }
    }

    @Nested
    @DisplayName("assertDeletable")
    class AssertDeletable {

        @Test
        @DisplayName("业务角色允许删除")
        void shouldAllowBusinessRoleDelete() {
            Role role = Role.create("Op", "op", "operator", 5);
            assertDoesNotThrow(role::assertDeletable);
        }

        @Test
        @DisplayName("系统内置角色拒绝删除")
        void shouldRejectSystemRoleDelete() {
            Role role = Role.createSystemRole("超级管理员", "super_admin", "系统内置", 1, DataScope.ALL);
            DomainException ex = assertThrows(DomainException.class, role::assertDeletable);
            assertEquals(SystemErrorCode.ROLE_SYSTEM_PROTECTED, ex.getErrorCode());
        }
    }

    @Nested
    @DisplayName("enable / disable")
    class EnableDisable {

        @Test
        @DisplayName("应切换")
        void shouldToggle() {
            Role role = Role.create("R", "r", "x", 1);
            role.disable();
            assertEquals(RoleStatus.DISABLED, role.getStatus());
            assertFalse(role.isActive());
            role.enable();
            assertEquals(RoleStatus.NORMAL, role.getStatus());
            assertTrue(role.isActive());
        }

        @Test
        @DisplayName("系统内置角色拒绝禁用")
        void shouldRejectSystemRoleDisable() {
            Role role = Role.createSystemRole("超级管理员", "super_admin", "系统内置", 1, DataScope.ALL);
            DomainException ex = assertThrows(DomainException.class, role::disable);
            assertEquals(SystemErrorCode.ROLE_SYSTEM_PROTECTED, ex.getErrorCode());
        }
    }
}
