package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.domain.model.Blacklist;
import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.auth.core.domain.port.AccountBlacklistInfo;
import com.eagle.auth.core.domain.repository.BlacklistRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AccountBlacklistAdapter")
class AccountBlacklistAdapterTest {

    @Mock
    private BlacklistRepository blacklistRepository;

    @InjectMocks
    private AccountBlacklistAdapter adapter;

    @Test
    @DisplayName("空集合应直接返回空列表且不查询数据库")
    void shouldReturnEmptyWhenAccountIdsEmpty() {
        assertThat(adapter.findAccountBlacklists(Set.of())).isEmpty();
        verifyNoInteractions(blacklistRepository);
    }

    @Test
    @DisplayName("批量查询应过滤已过期黑名单记录")
    void shouldFilterExpiredRecordsInBatch() {
        Blacklist active = Blacklist.create(BlacklistType.ACCOUNT_ID, "10", "spam", null, 1L, "admin");
        ReflectionTestUtils.setField(active, "id", 100L);
        Blacklist expired = Blacklist.create(
                BlacklistType.ACCOUNT_ID, "20", "old", LocalDateTime.now().minusMinutes(5), 1L, "admin");
        ReflectionTestUtils.setField(expired, "id", 200L);

        when(blacklistRepository.findByTypeAndValueIn(eq(BlacklistType.ACCOUNT_ID), eq(Set.of("10", "20"))))
                .thenReturn(List.of(active, expired));

        List<AccountBlacklistInfo> result = adapter.findAccountBlacklists(Set.of(10L, 20L));

        assertThat(result).containsExactly(new AccountBlacklistInfo(100L, "10"));
    }
}
