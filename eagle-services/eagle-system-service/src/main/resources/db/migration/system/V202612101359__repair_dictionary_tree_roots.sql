-- 历史悬空或跨字典的父引用提升为根节点，保留现有字典项及其子树。
update sys_dict_item item
set parent_id = 0
where item.parent_id <> 0
  and not exists (
      select 1 from sys_dict_item parent
      where parent.id = item.parent_id and parent.dict_id = item.dict_id
  );

-- 旧接口也能保存自引用或环。每个环只断开最小 ID 的父边。
with recursive rooted(dict_id, id) as (
    select dict_id, id from sys_dict_item where parent_id = 0
    union all
    select child.dict_id, child.id from rooted r
    join sys_dict_item child on child.dict_id = r.dict_id and child.parent_id = r.id
), ancestors(dict_id, item_id, ancestor_id) as (
    select item.dict_id, item.id, item.parent_id from sys_dict_item item
    where not exists (select 1 from rooted r where r.id = item.id)
    union
    select a.dict_id, a.item_id, p.parent_id
    from ancestors a
    join sys_dict_item p on p.id = a.ancestor_id and p.dict_id = a.dict_id
    where p.parent_id <> 0
)
update sys_dict_item
set parent_id = 0
where id in (
    select item_id from ancestors
    group by item_id
    having min(ancestor_id) = item_id and bool_or(ancestor_id = item_id)
);
