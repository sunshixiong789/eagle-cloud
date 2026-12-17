ALTER TABLE sys_role ADD COLUMN custom_accounts varchar(2000);
ALTER TABLE sys_role ADD CONSTRAINT ck_role_custom_accounts CHECK
    (custom_accounts IS NULL OR (role_type = 'BUSINESS' AND data_scope = 'CUSTOM'
        AND custom_accounts ~ '^[1-9][0-9]*(,[1-9][0-9]*)*$'));
