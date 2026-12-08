package com.eagle.system.base.infrastructure.messaging;

import com.eagle.system.base.domain.model.DeadLetterRecord;
import com.eagle.system.base.domain.repository.DeadLetterRecordRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class DeadLetterStoreAdapterTest {

    @Test
    @DisplayName("共享死信表保留原始投递信息并将记录标为待处理")
    void shouldPersistPendingDeliveryWithOriginalMetadata() {
        var repository = mock(DeadLetterRecordRepository.class);
        var adapter = new DeadLetterStoreAdapter(repository);
        String payload = "{\"accountId\":42}";

        adapter.save("evt", "eagle_auth_events", "account.deleted", "system_account_deleted", 16, payload, "失败原因");

        var record = ArgumentCaptor.forClass(DeadLetterRecord.class);
        verify(repository).save(record.capture());
        assertThat(record.getValue())
                .extracting(DeadLetterRecord::getEventId, DeadLetterRecord::getTopic, DeadLetterRecord::getTag,
                        DeadLetterRecord::getConsumerGroup, DeadLetterRecord::getTotalAttempts,
                        DeadLetterRecord::getPayload, DeadLetterRecord::getErrorMessage, DeadLetterRecord::getStatus)
                .containsExactly("evt", "eagle_auth_events", "account.deleted", "system_account_deleted", 16,
                        payload, "失败原因", "PENDING");
    }
}
