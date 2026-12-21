-- 存量公告已经触发过发布事件，升级时不能再次广播。
ALTER TABLE announcement ADD COLUMN publication_pending boolean NOT NULL DEFAULT false;
CREATE INDEX idx_announcement_due ON announcement(publish_time, id) WHERE publication_pending;
