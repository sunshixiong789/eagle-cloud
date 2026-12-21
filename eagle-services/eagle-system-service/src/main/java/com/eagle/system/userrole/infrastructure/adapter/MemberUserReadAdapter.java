package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.domain.repository.UserSummary;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.query.QueryUtils;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Objects;

@Component
@RequiredArgsConstructor
class MemberUserReadAdapter implements MemberUserReads {
    private final TenantMembershipQuery membership;
    private final UserRepository users;
    private final EntityManager em;

    @Override
    public Specification<User> active(String tenant) {
        return filter(tenant, null);
    }

    private Specification<User> filter(String tenant, @Nullable Long role) {
        var members = membership.activeAccounts(tenant, role);
        return (root, query, cb) -> members.matches(cb, Objects.requireNonNull(query), root.get("accountId"));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<User> byRole(String tenant, Long role, Pageable page) {
        return users.findAll(filter(tenant, role), stable(page));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<UserSummary> summaries(String tenant, Pageable page) {
        var sorted = stable(page);
        var cb = em.getCriteriaBuilder();
        var query = cb.createQuery(Summary.class);
        var user = query.from(User.class);
        var spec = active(tenant);
        query.select(cb.construct(Summary.class, user.get("id"), user.get("username"), user.get("email"),
                        user.get("profile").get("name"), user.get("createTime")))
                .where(Objects.requireNonNull(spec.toPredicate(user, query, cb)))
                .orderBy(QueryUtils.toOrders(sorted.getSort(), user, cb));
        var rows = em.createQuery(query);
        if (sorted.isPaged()) {
            rows.setFirstResult(Math.toIntExact(sorted.getOffset())).setMaxResults(sorted.getPageSize());
        }
        return PageableExecutionUtils.getPage(rows.getResultList(), sorted, () -> users.count(spec))
                .map(summary -> summary);
    }

    private static Pageable stable(Pageable page) {
        if (page.isUnpaged() || page.getSort().getOrderFor("id") != null) {
            return page;
        }
        return PageRequest.of(page.getPageNumber(), page.getPageSize(), page.getSort().and(Sort.by("id")));
    }

    @Override
    @Transactional(readOnly = true)
    public Counts counts(String tenant, String admin, LocalDateTime since) {
        var cb = em.getCriteriaBuilder();
        var query = cb.createTupleQuery();
        var user = query.from(User.class);
        var recent = cb.<Long>selectCase().when(cb.greaterThanOrEqualTo(user.get("createTime"), since), 1L)
                .otherwise(cb.nullLiteral(Long.class));
        query.select(cb.tuple(cb.count(user), cb.count(recent))).where(
                membership.activeAccounts(tenant, null).matches(cb, query, user.get("accountId")),
                cb.notEqual(cb.lower(user.get("username")), cb.lower(cb.literal(admin))));
        var totals = em.createQuery(query).getSingleResult();
        return new Counts(totals.get(0, Long.class), totals.get(1, Long.class));
    }

    private record Summary(Long getId, String getUsername, @Nullable String getEmail,
                           @Nullable String getFullName, LocalDateTime getCreateTime) implements UserSummary {}
}
