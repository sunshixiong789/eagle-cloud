package com.eagle.auth.core.infrastructure.security;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Objects;

/** 登录落点归 Auth 所有，角色与可用成员始终由 System 重新判定。 */
@Component
@RequiredArgsConstructor
public class TenantSelectionStore {
    static final String ORDER = "eagle.tenantSelectionOrder";
    private final JdbcTemplate jdbc;

    long begin() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT nextval('auth_tenant_selection_order')", Long.class));
    }

    void confirm(long account, String tenant, long order) {
        jdbc.queryForObject("SELECT auth_confirm_tenant(?, ?, ?)", Boolean.class, account, tenant, order);
    }

    public @Nullable String preferred(long account) {
        return jdbc.queryForObject("SELECT (SELECT tenant_id FROM auth_tenant_selection WHERE account_id=?)",
                String.class, account);
    }

    public void delete(long account) {
        jdbc.update("DELETE FROM auth_tenant_selection WHERE account_id = ?", account);
    }
}
