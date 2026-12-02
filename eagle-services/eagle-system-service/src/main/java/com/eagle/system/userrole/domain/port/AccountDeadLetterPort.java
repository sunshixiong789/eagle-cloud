package com.eagle.system.userrole.domain.port;

public interface AccountDeadLetterPort {

    void save(String eventId, String topic, String tag, String consumerGroup,
              int totalAttempts, String payload, String errorMessage);
}
