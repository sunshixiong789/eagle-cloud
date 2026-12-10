-- 旧版在单租户模式下创建业务租户时，两个预置角色可能只存在于平台租户。
insert into sys_role (tenant_id, role_code, role_name, role_desc, sort_order, data_scope,
                      role_type, status, create_time, version)
select t.tenant_id, r.code, r.name, r.description, r.sort_order, r.scope, 'SYSTEM', 'NORMAL', current_timestamp, 0
from sys_tenant t
cross join (values ('admin', '租户管理员', '拥有当前租户所有管理权限', 1, 'ALL'),
                   ('user', '普通用户', '拥有基础查看权限', 2, 'SELF')) as r(code, name, description, sort_order, scope)
where t.tenant_id <> '0'
  and not exists (select 1 from sys_role p where p.tenant_id = t.tenant_id
                  and p.role_type = 'SYSTEM' and p.role_code = 'super_admin')
on conflict (tenant_id, role_code) do nothing;

-- 只替换 Owner 已有的平台 admin 引用。未持有该权限的成员及其他角色分配保持原样。
with old_links as (
    delete from sys_tenant_member_role mr
    using sys_tenant_member m, sys_role old_admin, sys_role own_admin
    where mr.member_id = m.id and m.owner
      and old_admin.id = mr.role_id and old_admin.role_code = 'admin' and old_admin.role_type = 'SYSTEM'
      and old_admin.tenant_id <> m.tenant_id
      and (old_admin.tenant_id = '0' or exists (
          select 1 from sys_role p where p.tenant_id = old_admin.tenant_id
              and p.role_type = 'SYSTEM' and p.role_code = 'super_admin'))
      and own_admin.tenant_id = m.tenant_id and own_admin.role_code = 'admin' and own_admin.role_type = 'SYSTEM'
    returning mr.member_id, own_admin.id as role_id
)
insert into sys_tenant_member_role (member_id, role_id)
select member_id, role_id from old_links
on conflict (member_id, role_id) do nothing;
