ALTER TABLE user_message_failure
    ADD COLUMN failure_kind varchar(32) NOT NULL DEFAULT 'DELIVERY_FAILED';
COMMENT ON COLUMN user_message_failure.failure_kind IS 'DELIVERY_FAILED 投递失败，INTENT_CONFLICT 业务键冲突';
