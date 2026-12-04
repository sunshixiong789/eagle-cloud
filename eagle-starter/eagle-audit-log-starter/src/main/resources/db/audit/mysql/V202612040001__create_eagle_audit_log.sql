CREATE TABLE IF NOT EXISTS eagle_audit_log (
    id            BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    service_id    VARCHAR(64)  NOT NULL,
    operator_id   VARCHAR(64)  NULL,
    operator_name VARCHAR(128) NULL,
    module        VARCHAR(64)  NOT NULL,
    action        VARCHAR(128) NOT NULL,
    request_args  TEXT         NULL,
    response_data TEXT         NULL,
    client_ip     VARCHAR(64)  NULL,
    user_agent    VARCHAR(512) NULL,
    cost_ms       BIGINT       NOT NULL DEFAULT 0,
    success       TINYINT(1)   NOT NULL,
    error_message TEXT         NULL,
    occurred_at   DATETIME(6)  NOT NULL,
    INDEX idx_audit_log_occurred_at (occurred_at),
    INDEX idx_audit_log_operator (operator_id, occurred_at),
    INDEX idx_audit_log_module (module, occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
