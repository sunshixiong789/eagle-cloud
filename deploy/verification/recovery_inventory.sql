-- 调用方先冻结写入并设置 eagle.recovery_scope。仅返回表名、行数和摘要，不导出行数据。
SET TIME ZONE 'UTC';
SET DateStyle = 'ISO, YMD';
SET bytea_output = 'hex';
SET row_security = off;

CREATE OR REPLACE FUNCTION pg_temp.recovery_inventory()
RETURNS TABLE (relation_name text, row_count bigint, digest text)
LANGUAGE plpgsql STABLE AS $body$
DECLARE
    scope text := current_setting('eagle.recovery_scope');
    required text[] := '{}';
    relations text[];
    item text;
BEGIN
    IF scope NOT IN ('auth', 'system', 'monolith') THEN
        RAISE EXCEPTION 'invalid recovery scope';
    END IF;
    IF scope IN ('auth', 'monolith') THEN
        required := required || ARRAY['auth_account', 'oauth2_client', 'oauth2_authorization',
            'oauth2_authorization_consent', 'outbox_record', 'outbox_instance', 'outbox_partition'];
    END IF;
    IF scope IN ('system', 'monolith') THEN
        required := required || ARRAY['sys_user', 'sys_account_lifecycle', 'sys_tenant', 'sys_role',
            'sys_tenant_member', 'sys_tenant_member_role', 'sys_tenant_invitation', 'sys_dict',
            'sys_dict_item', 'sys_snapshot_revision'];
    END IF;
    -- 分区通过根表遍历一次。必备表只防止选错库，实际清单由目录生成，空表也参与比较。
    SELECT array_agg(c.relname::text ORDER BY c.relname) INTO relations
      FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND NOT c.relispartition;
    IF relations IS NULL OR NOT required <@ relations THEN
        RAISE EXCEPTION 'incomplete recovery schema for %', scope;
    END IF;
    FOREACH item IN ARRAY relations LOOP
        IF item !~ '^[a-z_][a-z0-9_]*$' THEN
            RAISE EXCEPTION 'unsupported recovery table name';
        END IF;
        -- 固定长度行摘要按字节排序，重复行计入。分块聚合避免单表拼接所有行摘要超过 bytea 限制。
        RETURN QUERY EXECUTE format($query$
            WITH rows AS (
                SELECT sha256(convert_to(to_jsonb(t)::text, 'UTF8')) AS h FROM public.%I t
            ), blocks AS (
                SELECT block, count(*) AS n, sha256(string_agg(h, ''::bytea ORDER BY h)) AS b
                FROM (SELECT h, (row_number() OVER (ORDER BY h) - 1) / 4096 AS block FROM rows) r
                GROUP BY block
            )
            SELECT %L::text, coalesce(sum(n), 0)::bigint,
                   encode(sha256(coalesce(string_agg(b, ''::bytea ORDER BY block), ''::bytea)), 'hex')
            FROM blocks
        $query$, item, item);
    END LOOP;
END
$body$;

SELECT * FROM pg_temp.recovery_inventory() ORDER BY relation_name COLLATE "C";
