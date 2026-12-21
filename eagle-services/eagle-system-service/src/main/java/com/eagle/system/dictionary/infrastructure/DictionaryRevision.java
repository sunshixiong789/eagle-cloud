package com.eagle.system.dictionary.infrastructure;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 共享字典单查和批查使用同一个已提交代次，读失败时禁止猜测旧键。 */
@Component
@RequiredArgsConstructor
public class DictionaryRevision {
    private final JdbcClient jdbc;

    public long current() {
        return jdbc.sql("select revision from sys_snapshot_revision where scope='dictionary'")
                .query(Long.class).optional().orElse(0L);
    }
}
