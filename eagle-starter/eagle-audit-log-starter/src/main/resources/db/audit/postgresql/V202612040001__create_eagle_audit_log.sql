CREATE TABLE IF NOT EXISTS eagle_audit_log (
    id            BIGSERIAL    PRIMARY KEY,
    service_id    VARCHAR(64)  NOT NULL,
    tenant_id     VARCHAR(64)  NOT NULL DEFAULT '0',
    operator_id   VARCHAR(64),
    operator_name VARCHAR(128),
    module        VARCHAR(64)  NOT NULL,
    action        VARCHAR(128) NOT NULL,
    request_args  TEXT,
    response_data TEXT,
    client_ip     VARCHAR(64),
    user_agent    VARCHAR(512),
    cost_ms       BIGINT       NOT NULL DEFAULT 0,
    success       BOOLEAN      NOT NULL,
    error_message TEXT,
    occurred_at   TIMESTAMP    NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_audit_log_occurred_at ON eagle_audit_log (occurred_at);
CREATE INDEX IF NOT EXISTS idx_audit_log_operator ON eagle_audit_log (operator_id, occurred_at);
CREATE INDEX IF NOT EXISTS idx_audit_log_module ON eagle_audit_log (module, occurred_at);
CREATE INDEX IF NOT EXISTS idx_audit_log_tenant ON eagle_audit_log (tenant_id, occurred_at);
