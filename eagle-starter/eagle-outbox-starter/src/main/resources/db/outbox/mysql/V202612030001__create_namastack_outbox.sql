-- 基于 Namastack JDBC 1.10.1 MySQL schema，保留微秒精度和区分大小写的排序键。
CREATE TABLE outbox_record
(
    id             VARCHAR(255)  PRIMARY KEY,
    status         VARCHAR(20)   NOT NULL,
    record_key     VARCHAR(255)  NOT NULL,
    record_type    VARCHAR(255)  NOT NULL,
    payload        LONGTEXT      NOT NULL,
    context        LONGTEXT,
    created_at     TIMESTAMP(6)  NOT NULL,
    completed_at   TIMESTAMP(6)  NULL,
    failure_count  INT           NOT NULL,
    failure_reason VARCHAR(1000),
    next_retry_at  TIMESTAMP(6)  NOT NULL,
    partition_no   INT           NOT NULL,
    handler_id     VARCHAR(1000) NOT NULL,
    INDEX idx_outbox_record_record_key_created (record_key, created_at),
    INDEX idx_outbox_record_partition_status_retry (partition_no, status, next_retry_at),
    INDEX idx_outbox_record_status_retry (status, next_retry_at),
    INDEX idx_outbox_record_status (status),
    INDEX idx_outbox_record_record_key_completed_created (record_key, completed_at, created_at),
    INDEX idx_outbox_record_status_completed (status, completed_at, id),
    INDEX idx_outbox_record_status_created (status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_bin;

CREATE TABLE outbox_instance
(
    instance_id    VARCHAR(255) PRIMARY KEY,
    hostname       VARCHAR(255) NOT NULL,
    port           INT          NOT NULL,
    status         VARCHAR(50)  NOT NULL,
    started_at     TIMESTAMP(6) NOT NULL,
    last_heartbeat TIMESTAMP(6) NOT NULL,
    created_at     TIMESTAMP(6) NOT NULL,
    updated_at     TIMESTAMP(6) NOT NULL,
    INDEX idx_outbox_instance_status_heartbeat (status, last_heartbeat),
    INDEX idx_outbox_instance_last_heartbeat (last_heartbeat),
    INDEX idx_outbox_instance_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_bin;

CREATE TABLE outbox_partition
(
    partition_number INT          PRIMARY KEY,
    instance_id      VARCHAR(255),
    version          BIGINT       NOT NULL DEFAULT 0,
    updated_at       TIMESTAMP(6) NOT NULL,
    INDEX idx_outbox_partition_instance_id (instance_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_bin;
