package com.eagle.system.base.infrastructure.messaging;

import com.eagle.amqp.support.MalformedMessageStore;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class JdbcMalformedMessageStore implements MalformedMessageStore {

    private final JdbcTemplate jdbc;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean save(String fingerprint, String queue, byte[] payload) {
        return jdbc.update("""
                INSERT INTO sys_amqp_quarantine (fingerprint, queue_name, payload) VALUES (?, ?, ?)
                ON CONFLICT (fingerprint) DO NOTHING
                """, fingerprint, queue, payload) == 1;
    }
}
