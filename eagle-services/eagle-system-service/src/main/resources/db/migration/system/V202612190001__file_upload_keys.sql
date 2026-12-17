ALTER TABLE sys_file ADD COLUMN upload_key_hash varchar(64), ADD COLUMN content_hash varchar(64);
CREATE UNIQUE INDEX uk_file_upload_key ON sys_file (tenant_id, uploaded_by, upload_key_hash)
    WHERE upload_key_hash IS NOT NULL;
CREATE INDEX idx_file_quota ON sys_file (tenant_id, deleted) INCLUDE (size);
