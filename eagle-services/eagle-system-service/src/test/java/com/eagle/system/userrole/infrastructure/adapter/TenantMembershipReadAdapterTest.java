package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.tenant.query.TenantAuthorizationSnapshot;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.domain.port.MembershipReads;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class TenantMembershipReadAdapterTest {

    private final TenantMembershipQuery query = mock(TenantMembershipQuery.class);
    private final MembershipReads reads = new TenantMembershipReadAdapter(query);

    @Test
    @DisplayName("保留默认缺席、平台免成员和偏好失效回退后的实际租户")
    void shouldMapAuthoritativeTenantWhenResolvingMembership() {
        when(query.resolveAuthorization(1L, null, false)).thenReturn(Optional.empty());
        when(query.resolveAuthorization(1L, "alpha", true))
                .thenReturn(Optional.of(new TenantAuthorizationSnapshot("alpha", Set.of(), false)));
        when(query.resolvePreferred(1L, "inactive"))
                .thenReturn(Optional.of(new TenantAuthorizationSnapshot("beta", Set.of(7L), true)));

        assertThat(reads.resolveAuthorization(1L, null, false)).isEmpty();
        assertThat(reads.resolveAuthorization(1L, "alpha", true))
                .contains(new MembershipReads.Selection("alpha", Set.of(), false));
        assertThat(reads.resolvePreferred(1L, "inactive"))
                .contains(new MembershipReads.Selection("beta", Set.of(7L), true));
        verify(query).resolveAuthorization(1L, null, false);
        verify(query).resolveAuthorization(1L, "alpha", true);
        verify(query).resolvePreferred(1L, "inactive");
        verifyNoMoreInteractions(query);
    }

    @Test
    @DisplayName("按原页批量读取成员角色，角色引用查询故障阻断删除")
    void shouldPreserveBatchAndFailClosedWhenCheckingReferences() {
        var accounts = List.of(1L, 2L);
        var roles = Map.of(1L, Set.of(8L));
        var failure = new IllegalStateException("查询失败");
        when(query.findMemberRoleIdsByAccountIds("alpha", accounts)).thenReturn(roles);
        when(query.isRoleReferenced("alpha", 8L)).thenThrow(failure);

        assertThat(reads.findMemberRoleIdsByAccountIds("alpha", accounts)).isEqualTo(roles);
        assertThatThrownBy(() -> reads.isRoleReferenced("alpha", 8L)).isSameAs(failure);
        verify(query).findMemberRoleIdsByAccountIds("alpha", accounts);
        verify(query).isRoleReferenced("alpha", 8L);
        verifyNoMoreInteractions(query);
    }
}
