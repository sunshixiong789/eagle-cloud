package com.eagle.auth.core.infrastructure.event;

import io.namastack.outbox.OutboxPayloadSerializer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 按类型和原文精确隔离无法解码的 NEW 记录，避免同一业务键的后续事件永远无法读取。 */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "namastack.outbox.enabled", matchIfMissing = true)
class GuardedOutboxSerializer implements OutboxPayloadSerializer {

    private final JsonMapper mapper;
    private final JdbcTemplate jdbc;

    @Override
    public String serialize(Object payload) {
        return mapper.writeValueAsString(payload);
    }

    @Override
    public <T> T deserialize(String serialized, Class<T> type) {
        try {
            T decoded = mapper.readValue(serialized, type);
            if (decoded != null) {
                return decoded;
            }
        } catch (JacksonException malformed) {
            // Jackson 的异常链可能包含原文，不能传递给轮询器日志。
        }
        try {
            var ids = jdbc.queryForList("""
                    UPDATE outbox_record SET status='FAILED', failure_reason='MALFORMED_PAYLOAD',
                        failure_count=failure_count+1
                    WHERE status='NEW' AND record_type=? AND payload=?
                    RETURNING id
                    """, String.class, type.getName(), serialized);
            for (String id : ids) {
                log.error("Outbox 载荷已隔离 recordId={}, type={}", id, type.getSimpleName());
            }
        } catch (RuntimeException unavailable) {
            log.error("Outbox 隔离失败，保留记录 type={}, reason={}", type.getSimpleName(),
                    unavailable.getClass().getSimpleName());
        }
        throw new IllegalStateException("outbox payload unavailable");
    }
}
