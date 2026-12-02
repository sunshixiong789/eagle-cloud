package com.eagle.system.log.domain.port;

public interface LoginDeadLetterPort {

    void save(String eventId, String topic, String tag, String consumerGroup,
              int totalAttempts, String payload, String errorMessage);
}
