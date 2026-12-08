create table test_system_user (
    id bigint primary key,
    display_name varchar(64) not null
);

create table eagle_audit_log (
    id bigint primary key,
    occurred_at timestamp not null,
    operator varchar(64),
    module varchar(64)
);

create index idx_audit_log_occurred_at on eagle_audit_log (occurred_at);
create index idx_audit_log_operator on eagle_audit_log (operator);
create index idx_audit_log_module on eagle_audit_log (module);
