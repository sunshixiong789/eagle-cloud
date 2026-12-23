package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.tenant.query.TenantAuthorizationSnapshot;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.domain.port.MembershipReads;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
@RequiredArgsConstructor
class TenantMembershipReadAdapter implements MembershipReads {

    private final TenantMembershipQuery query;

    @Override
    public Optional<Selection> resolveAuthorization(Long accountId, @Nullable String requestedTenantId, boolean platformAdmin) {
        return query.resolveAuthorization(accountId, requestedTenantId, platformAdmin)
                .map(TenantMembershipReadAdapter::selection);
    }

    @Override
    public Optional<Selection> resolvePreferred(Long accountId, String preferred) {
        return query.resolvePreferred(accountId, preferred).map(TenantMembershipReadAdapter::selection);
    }

    @Override
    public Map<Long, Set<Long>> findMemberRoleIdsByAccountIds(String tenantId, Collection<Long> accountIds) {
        return query.findMemberRoleIdsByAccountIds(tenantId, accountIds);
    }

    @Override
    public boolean isRoleReferenced(String tenantId, Long roleId) {
        return query.isRoleReferenced(tenantId, roleId);
    }

    private static Selection selection(TenantAuthorizationSnapshot snapshot) {
        return new Selection(snapshot.tenantId(), snapshot.roleIds(), snapshot.member());
    }
}
