package com.eagle.datajpa.flyway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("IdempotentSharedTableResourceProvider")
class IdempotentSharedTableResourceProviderTest {

    @Test
    @DisplayName("normalizeSharedDdl 应将 idx_audit_log_tenant 索引改写为 if not exists 且不重复改写")
    void shouldNormalizeAuditLogTenantIndexIdempotently() {
        String rawSql = """
                create table eagle_audit_log (id bigint primary key, tenant_id varchar(64));
                create index idx_audit_log_tenant on eagle_audit_log (tenant_id);
                CREATE INDEX idx_audit_log_occurred_at ON eagle_audit_log (id);
                """;

        String normalized = IdempotentSharedTableResourceProvider.normalizeSharedDdl(rawSql);

        assertThat(normalized)
                .contains("create table if not exists eagle_audit_log")
                .contains("create index if not exists idx_audit_log_tenant")
                .contains("create index if not exists idx_audit_log_occurred_at");

        String alreadyIdempotent = "create index if not exists idx_audit_log_tenant on eagle_audit_log (tenant_id);";
        assertThat(IdempotentSharedTableResourceProvider.normalizeSharedDdl(alreadyIdempotent))
                .isEqualTo(alreadyIdempotent);
    }
}
