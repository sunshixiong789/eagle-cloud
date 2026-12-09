-- Phase 3：业务表列级多租户隔离迁移（sys_file, user_message, announcement, user_announcement_cursor, sys_log）及 sys_dead_letter 元数据列

-- 1. sys_file
alter table sys_file
    add column if not exists tenant_id varchar(64) not null default '0';

comment on column sys_file.tenant_id is
    '租户 ID';

drop index if exists idx_file_uploaded_by;

create index if not exists idx_file_tenant_uploaded_by
    on sys_file (tenant_id, uploaded_by);

-- 2. user_message
alter table user_message
    add column if not exists tenant_id varchar(64) not null default '0';

comment on column user_message.tenant_id is
    '租户 ID';

alter table user_message
    drop constraint if exists uk_user_message_biz_key;

drop index if exists uk_user_message_biz_key;
drop index if exists idx_user_message_user_id;
drop index if exists idx_user_message_user_unread;

alter table user_message
    add constraint uk_user_message_tenant_biz_key unique (tenant_id, biz_key);

create index if not exists idx_user_message_tenant_user_id
    on user_message (tenant_id, user_id);

create index if not exists idx_user_message_tenant_user_unread
    on user_message (tenant_id, user_id, is_read);

-- 3. announcement
alter table announcement
    add column if not exists tenant_id varchar(64) not null default '0';

comment on column announcement.tenant_id is
    '租户 ID';

drop index if exists idx_announcement_publish_expire;
drop index if exists idx_announcement_revoked;

create index if not exists idx_announcement_tenant_publish_expire
    on announcement (tenant_id, publish_time, expire_time);

create index if not exists idx_announcement_tenant_revoked
    on announcement (tenant_id, revoked);

-- 4. user_announcement_cursor
alter table user_announcement_cursor
    add column if not exists tenant_id varchar(64) not null default '0';

comment on column user_announcement_cursor.tenant_id is
    '租户 ID';

alter table user_announcement_cursor
    drop constraint if exists uk_user_announcement_cursor_user;

drop index if exists uk_user_announcement_cursor_user;

alter table user_announcement_cursor
    add constraint uk_user_announcement_cursor_tenant_user unique (tenant_id, user_id);

-- 5. sys_log
alter table sys_log
    add column if not exists tenant_id varchar(64) not null default '0';

comment on column sys_log.tenant_id is
    '租户 ID';

drop index if exists idx_log_type;
drop index if exists idx_create_time;
drop index if exists idx_user_id;

create index if not exists idx_sys_log_tenant_type
    on sys_log (tenant_id, log_type);

create index if not exists idx_sys_log_tenant_create_time
    on sys_log (tenant_id, create_time);

create index if not exists idx_sys_log_tenant_user
    on sys_log (tenant_id, user_id);

-- 6. sys_dead_letter（保持平台全局表，仅补充可空 tenant_id 运维检索列）
alter table sys_dead_letter
    add column if not exists tenant_id varchar(64);

comment on column sys_dead_letter.tenant_id is
    '来源租户 ID（运维检索用，全局事件可为空）';

create index if not exists idx_dlr_tenant_id
    on sys_dead_letter (tenant_id);
