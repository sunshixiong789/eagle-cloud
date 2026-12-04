UPDATE outbox_record
SET status = 'NEW', failure_count = 0, failure_reason = NULL, next_retry_at = CURRENT_TIMESTAMP
WHERE id = ? AND status = 'FAILED';
