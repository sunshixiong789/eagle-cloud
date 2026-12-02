package com.eagle.system.base.infrastructure.messaging;

import com.eagle.system.base.domain.model.DeadLetterRecord;
import com.eagle.system.base.domain.repository.DeadLetterRecordRepository;
import com.eagle.system.log.domain.port.LoginDeadLetterPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class LoginDeadLetterAdapter implements LoginDeadLetterPort {

    private final DeadLetterRecordRepository repository;

    @Override
    public void save(String eventId, String topic, String tag, String consumerGroup,
                     int totalAttempts, String payload, String errorMessage) {
        repository.save(DeadLetterRecord.capture(eventId, topic, tag, consumerGroup,
                totalAttempts, payload, errorMessage));
    }
}
