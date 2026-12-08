create table eagle_audit_log (
    id bigint primary key
);
create index idx_audit_log_occurred_at on eagle_audit_log (id);
create index idx_audit_log_operator on eagle_audit_log (id);
create index idx_audit_log_module on eagle_audit_log (id);
create table mod_system_sample (
    id bigint primary key
);
