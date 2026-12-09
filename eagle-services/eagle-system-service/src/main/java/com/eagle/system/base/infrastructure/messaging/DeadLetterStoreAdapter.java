package com.eagle.system.base.infrastructure.messaging;

import com.eagle.system.base.domain.model.DeadLetterRecord;
import com.eagle.system.base.domain.port.DeadLetterStore;
import com.eagle.system.base.domain.repository.DeadLetterRecordRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class DeadLetterStoreAdapter implements DeadLetterStore {

    private final DeadLetterRecordRepository repository;

    @Override
    public void save(String eventId, String topic, String tag, String consumerGroup,
                     int totalAttempts, String payload, String errorMessage, @Nullable String tenantId) {
        repository.save(DeadLetterRecord.capture(eventId, topic, tag, consumerGroup,
                totalAttempts, payload, errorMessage, tenantId));
    }
}
