CREATE TABLE sys_account_lifecycle
(
    account_id BIGINT  PRIMARY KEY,
    deleted    BOOLEAN NOT NULL
);

COMMENT ON TABLE sys_account_lifecycle IS '注册与删除事件的串行化状态及永久删除标记';
