package com.eagle.amqp.support;

import com.eagle.common.alert.AlertEvent;
import com.eagle.common.alert.AlertService;
import com.eagle.common.alert.AlertSeverity;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.amqp.ImmediateRequeueAmqpException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/** 单次投递内有限退避；存储持续故障时停止该队列的容器，等待人工恢复。 */
@Slf4j
public final class DeadLetterQuarantine {

    private final MalformedMessageStore store;
    private final @Nullable AlertService alerts;
    private final Consumer<String> stop;
    private final LongConsumer pause;

    public DeadLetterQuarantine(MalformedMessageStore store, @Nullable AlertService alerts, Consumer<String> stop) {
        this(store, alerts, stop, millis -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
    }

    DeadLetterQuarantine(MalformedMessageStore store, @Nullable AlertService alerts, Consumer<String> stop,
                         LongConsumer pause) {
        this.store = store;
        this.alerts = alerts;
        this.stop = stop;
        this.pause = pause;
    }

    void capture(String queue, byte[] payload) {
        String id = fingerprint(queue, payload);
        for (int attempt = 1; attempt <= 3 && !Thread.currentThread().isInterrupted(); attempt++) {
            try {
                if (store.save(id, queue, payload)) {
                    alert(queue, id, "损坏死信已隔离");
                }
                return;
            } catch (RuntimeException failure) {
                log.warn("死信隔离失败 queue={}, id={}, attempt={}, reason={}",
                        queue, id, attempt, failure.getClass().getSimpleName());
                if (attempt < 3) {
                    pause.accept(attempt * 1000L);
                }
            }
        }
        alert(queue, id, "死信隔离不可用，需检查队列并恢复消费");
        try {
            stop.accept(queue);
        } catch (RuntimeException failure) {
            log.error("暂停死信容器失败 queue={}, id={}", queue, id);
            pause.accept(30000L);
        }
        throw new ImmediateRequeueAmqpException("quarantine unavailable: " + id);
    }

    private void alert(String queue, String id, String title) {
        log.error("{} queue={}, id={}", title, queue, id);
        if (alerts != null) {
            try {
                alerts.send(new AlertEvent(AlertSeverity.ERROR, "amqp", "mq-dlq", title, title,
                        Map.of("queue", queue, "id", id), null, Instant.now()));
            } catch (RuntimeException failure) {
                log.error("隔离告警发送失败 id={}", id);
            }
        }
    }

    private static String fingerprint(String queue, byte[] payload) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(queue.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            return HexFormat.of().formatHex(digest.digest(payload));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
