package com.eagle.system.tenant.domain.model;

import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.event.TenantCreatedEvent;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.AbstractAggregateRoot;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Tenant 与 TenantMember 领域模型测试")
class TenantDomainTest {

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @SuppressWarnings("unchecked")
    private static Collection<Object> domainEvents(AbstractAggregateRoot<?> aggregate) {
        try {
            Method method = AbstractAggregateRoot.class.getDeclaredMethod("domainEvents");
            method.setAccessible(true);
            return (Collection<Object>) method.invoke(aggregate);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Nested
    @DisplayName("Tenant 聚合根")
    class TenantTests {

        @Test
        @DisplayName("create：应校验并创建 ACTIVE 租户且注册 TenantCreatedEvent")
        void shouldCreateTenantAndRegisterEvent() {
            TenantProperties props = new TenantProperties();
            props.setEnabled(true);
            TenantRuntime.configureForTest(props);
            TenantContextHolder.setTenantId("0");

            LocalDateTime expireAt = LocalDateTime.of(2030, 1, 1, 0, 0);
            Tenant tenant = Tenant.create(
                    "t_acme",
                    "  Acme Corp  ",
                    " acme.example.com ",
                    " Alice ",
                    " ",
                    expireAt,
                    100,
                    88L
            );

            assertThat(tenant.getTenantId()).isEqualTo("t_acme");
            assertThat(tenant.getName()).isEqualTo("Acme Corp");
            assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);
            assertThat(tenant.getDomain()).isEqualTo("acme.example.com");
            assertThat(tenant.getContactName()).isEqualTo("Alice");
            assertThat(tenant.getContactPhone()).isNull();
            assertThat(tenant.getExpireTime()).isEqualTo(expireAt);
            assertThat(tenant.getMaxMembers()).isEqualTo(100);

            Collection<Object> events = domainEvents(tenant);
            assertThat(events).hasSize(1);
            TenantCreatedEvent event = (TenantCreatedEvent) events.iterator().next();
            assertThat(event.getCreatedTenantId()).isEqualTo("t_acme");
            assertThat(event.getTenantId()).isEqualTo("0");
            assertThat(event.getOwnerAccountId()).isEqualTo(88L);
        }

        @Test
        @DisplayName("create：非法租户编码应抛出 TENANT_ID_INVALID")
        void shouldRejectInvalidTenantId() {
            assertThatThrownBy(() -> Tenant.create("__ROOT__", "Root", null, null, null, null, null, null))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantContextErrorCode.TENANT_ID_INVALID);

            assertThatThrownBy(() -> Tenant.create("invalid space", "Bad", null, null, null, null, null, null))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantContextErrorCode.TENANT_ID_INVALID);
        }

        @Test
        @DisplayName("create：空名称或非正成员配额应抛出 INVALID_PARAMETER")
        void shouldRejectBlankNameOrInvalidQuota() {
            assertThatThrownBy(() -> Tenant.create("t_a", "  ", null, null, null, null, null, null))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(CommonErrorCode.INVALID_PARAMETER);

            assertThatThrownBy(() -> Tenant.create("t_a", "Acme", null, null, null, null, 0, null))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(CommonErrorCode.INVALID_PARAMETER);
        }

        @Test
        @DisplayName("createDefault：应创建默认租户且不发布 TenantCreatedEvent")
        void shouldCreateDefaultTenantWithoutEvent() {
            Tenant tenant = Tenant.createDefault("0", "默认租户");

            assertThat(tenant.getTenantId()).isEqualTo("0");
            assertThat(tenant.getName()).isEqualTo("默认租户");
            assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);
            assertThat(domainEvents(tenant)).isEmpty();
        }

        @Test
        @DisplayName("updateInfo：应更新非空字段，已删除租户不可修改")
        void shouldUpdateInfoAndRejectDeletedTenant() {
            Tenant tenant = Tenant.create("t_acme", "Acme", "old.example.com", "Alice", "13800000000",
                    null, 50, null);
            LocalDateTime newExpire = LocalDateTime.of(2032, 6, 1, 0, 0);

            tenant.updateInfo("Acme New", null, "Bob", "13900000000", newExpire, 200);

            assertThat(tenant.getName()).isEqualTo("Acme New");
            assertThat(tenant.getDomain()).isEqualTo("old.example.com");
            assertThat(tenant.getContactName()).isEqualTo("Bob");
            assertThat(tenant.getContactPhone()).isEqualTo("13900000000");
            assertThat(tenant.getExpireTime()).isEqualTo(newExpire);
            assertThat(tenant.getMaxMembers()).isEqualTo(200);

            assertThatThrownBy(() -> tenant.updateInfo(" ", null, null, null, null, null))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(CommonErrorCode.INVALID_PARAMETER);

            assertThatThrownBy(() -> tenant.updateInfo(null, null, null, null, null, -1))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(CommonErrorCode.INVALID_PARAMETER);

            tenant.markDeleted();
            assertThatThrownBy(() -> tenant.updateInfo("AfterDelete", null, null, null, null, null))
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_SUSPENDED);
        }

        @Test
        @DisplayName("suspend / activate / markDeleted：默认租户 0 受保护，普通租户正常切换状态")
        void shouldProtectDefaultTenantAndToggleStatus() {
            Tenant defaultTenant = Tenant.createDefault("0", "默认租户");
            assertThatThrownBy(defaultTenant::suspend)
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.DEFAULT_TENANT_PROTECTED);
            assertThatThrownBy(defaultTenant::markDeleted)
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.DEFAULT_TENANT_PROTECTED);

            Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
            tenant.suspend();
            assertThat(tenant.getStatus()).isEqualTo(TenantStatus.SUSPENDED);

            tenant.activate();
            assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);

            tenant.markDeleted();
            assertThat(tenant.getStatus()).isEqualTo(TenantStatus.DELETED);
            assertThatThrownBy(tenant::activate)
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_SUSPENDED);
            assertThatThrownBy(tenant::suspend)
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_SUSPENDED);
        }

        @Test
        @DisplayName("assertAvailable / isAvailable：应校验停用、删除与过期边界")
        void shouldValidateAvailability() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 8, 12, 0);

            Tenant permanent = Tenant.create("t_perm", "Permanent", null, null, null, null, null, null);
            assertThat(permanent.isAvailable(now)).isTrue();
            assertThatCode(() -> permanent.assertAvailable(now)).doesNotThrowAnyException();

            Tenant future = Tenant.create("t_future", "Future", null, null, null,
                    now.plusDays(1), null, null);
            assertThat(future.isAvailable(now)).isTrue();
            assertThatCode(() -> future.assertAvailable(now)).doesNotThrowAnyException();

            Tenant expired = Tenant.create("t_expired", "Expired", null, null, null,
                    now, null, null);
            assertThat(expired.isAvailable(now)).isFalse();
            assertThatThrownBy(() -> expired.assertAvailable(now))
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_EXPIRED);

            Tenant suspended = Tenant.create("t_susp", "Suspended", null, null, null,
                    now.plusDays(1), null, null);
            suspended.suspend();
            assertThat(suspended.isAvailable(now)).isFalse();
            assertThatThrownBy(() -> suspended.assertAvailable(now))
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_SUSPENDED);

            Tenant deleted = Tenant.create("t_del", "Deleted", null, null, null,
                    now.plusDays(1), null, null);
            deleted.markDeleted();
            assertThat(deleted.isAvailable(now)).isFalse();
            assertThatThrownBy(() -> deleted.assertAvailable(now))
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_SUSPENDED);
        }
    }

    @Nested
    @DisplayName("TenantMember 聚合根")
    class TenantMemberTests {

        @Test
        @DisplayName("create：应初始化 ACTIVE 状态、Owner 标识与不可变角色集合")
        void shouldCreateMemberWithRoles() {
            TenantMember member = TenantMember.create("t_acme", 101L, true, Set.of(1L, 2L));

            assertThat(member.getTenantId()).isEqualTo("t_acme");
            assertThat(member.getAccountId()).isEqualTo(101L);
            assertThat(member.isOwner()).isTrue();
            assertThat(member.getStatus()).isEqualTo(TenantMemberStatus.ACTIVE);
            assertThat(member.isActive()).isTrue();
            assertThat(member.getJoinedAt()).isNotNull();
            assertThat(member.getLastActiveAt()).isNull();
            assertThat(member.getRoleIds()).containsExactlyInAnyOrder(1L, 2L);

            assertThatThrownBy(() -> member.getRoleIds().add(3L))
                    .isInstanceOf(UnsupportedOperationException.class);
        }

        @Test
        @DisplayName("create：允许空角色集合，但拒绝非法参数或超过 10 个角色")
        void shouldValidateMemberCreation() {
            TenantMember noRoles = TenantMember.create("t_acme", 102L, false, null);
            assertThat(noRoles.getRoleIds()).isEmpty();

            assertThatThrownBy(() -> TenantMember.create("t_acme", null, false, Set.of()))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(CommonErrorCode.INVALID_PARAMETER);

            Set<Long> elevenRoles = LongStream.rangeClosed(1, 11).boxed().collect(Collectors.toSet());
            assertThatThrownBy(() -> TenantMember.create("t_acme", 103L, false, elevenRoles))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED);
        }

        @Test
        @DisplayName("assignRoles：应支持更新、清空与超过 10 个角色拦截")
        void shouldAssignAndClearRolesWithLimit() {
            TenantMember member = TenantMember.create("t_acme", 101L, false, Set.of(1L));

            member.assignRoles(new HashSet<>(Set.of(2L, 3L)));
            assertThat(member.getRoleIds()).containsExactlyInAnyOrder(2L, 3L);

            member.assignRoles(null);
            assertThat(member.getRoleIds()).isEmpty();

            Set<Long> elevenRoles = LongStream.rangeClosed(1, 11).boxed().collect(Collectors.toSet());
            assertThatThrownBy(() -> member.assignRoles(elevenRoles))
                    .isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED);
        }

        @Test
        @DisplayName("promoteToOwner / demoteOwner / enable / disable / touchLastActive：应正确切换状态")
        void shouldUpdateOwnerStatusAndLastActive() {
            TenantMember member = TenantMember.create("t_acme", 101L, false, Set.of());

            member.promoteToOwner();
            assertThat(member.isOwner()).isTrue();
            member.demoteOwner();
            assertThat(member.isOwner()).isFalse();

            member.disable();
            assertThat(member.getStatus()).isEqualTo(TenantMemberStatus.DISABLED);
            assertThat(member.isActive()).isFalse();

            member.enable();
            assertThat(member.getStatus()).isEqualTo(TenantMemberStatus.ACTIVE);
            assertThat(member.isActive()).isTrue();

            LocalDateTime activeAt = LocalDateTime.of(2026, 12, 8, 18, 0);
            member.touchLastActive(activeAt);
            assertThat(member.getLastActiveAt()).isEqualTo(activeAt);
        }
    }

    @Test
    @DisplayName("TenantErrorCode：应包含 41001–41015 且错误码唯一")
    void shouldDefineAllTenantErrorCodesUniquely() {
        TenantErrorCode[] values = TenantErrorCode.values();
        assertThat(values).hasSize(15);
        Set<Integer> codes = Set.of(values).stream()
                .map(TenantErrorCode::getCode)
                .collect(Collectors.toSet());
        assertThat(codes).hasSize(15);
        assertThat(codes).containsExactlyInAnyOrder(
                41001, 41002, 41003, 41004, 41005, 41006, 41007,
                41008, 41009, 41010, 41011, 41012, 41013, 41014, 41015
        );
    }
}
