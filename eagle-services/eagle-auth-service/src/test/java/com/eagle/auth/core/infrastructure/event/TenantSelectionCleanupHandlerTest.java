package com.eagle.auth.core.infrastructure.event;

import com.eagle.auth.core.domain.event.AccountDeletedEvent;
import com.eagle.auth.core.infrastructure.security.TenantSelectionStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("账号删除同步清理选租记忆")
class TenantSelectionCleanupHandlerTest {

    @Mock
    private TenantSelectionStore selections;

    @Test
    @DisplayName("收到 AccountDeletedEvent 时清理对应账号的选租记录")
    void shouldDeleteTenantSelectionWhenAccountDeleted() {
        var handler = new TenantSelectionCleanupHandler(selections);

        handler.onAccountDeleted(new AccountDeletedEvent(42L));

        verify(selections).delete(42L);
    }
}
