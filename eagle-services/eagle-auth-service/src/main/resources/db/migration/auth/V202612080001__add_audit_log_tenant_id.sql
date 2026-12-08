alter table eagle_audit_log
    add column if not exists tenant_id varchar(64) not null default '0';

comment on column eagle_audit_log.tenant_id is
    '租户 ID';

create index if not exists idx_audit_log_tenant
    on eagle_audit_log (tenant_id, occurred_at);
