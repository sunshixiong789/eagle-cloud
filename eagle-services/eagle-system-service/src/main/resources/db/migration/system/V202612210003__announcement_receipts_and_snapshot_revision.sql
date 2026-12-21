-- 冻结升级时已读的存量集合。旧游标无法还原历史受众，定向内容保守地重新提示。
ALTER TABLE user_announcement_cursor ADD COLUMN read_ids text NOT NULL DEFAULT '';
UPDATE user_announcement_cursor c SET read_ids = coalesce((
    SELECT string_agg(a.id::text, ',' ORDER BY a.id)
    FROM announcement a
    WHERE a.tenant_id = c.tenant_id AND a.target_type = 'ALL'
      AND NOT a.revoked AND NOT a.publication_pending AND a.publish_time <= c.last_read_publish_time
), '');

-- 数据与代次同事务提交。旧请求最多回填旧键；回滚不会改变当前键。
CREATE TABLE sys_snapshot_revision (
    scope varchar(128) PRIMARY KEY,
    revision bigint NOT NULL
);
CREATE FUNCTION advance_snapshot_revision() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    target text := 'dictionary';
BEGIN
    IF TG_TABLE_NAME = 'announcement' THEN
        target := 'announcement:' || COALESCE(NEW.tenant_id, OLD.tenant_id);
    END IF;
    INSERT INTO sys_snapshot_revision(scope, revision) VALUES (target, 1)
    ON CONFLICT (scope) DO UPDATE SET revision = sys_snapshot_revision.revision + 1;
    RETURN NULL;
END $$;
CREATE TRIGGER announcement_revision AFTER INSERT OR UPDATE OR DELETE ON announcement
    FOR EACH ROW EXECUTE FUNCTION advance_snapshot_revision();
CREATE TRIGGER dict_revision AFTER INSERT OR UPDATE OR DELETE ON sys_dict
    FOR EACH STATEMENT EXECUTE FUNCTION advance_snapshot_revision();
CREATE TRIGGER dict_item_revision AFTER INSERT OR UPDATE OR DELETE ON sys_dict_item
    FOR EACH STATEMENT EXECUTE FUNCTION advance_snapshot_revision();
