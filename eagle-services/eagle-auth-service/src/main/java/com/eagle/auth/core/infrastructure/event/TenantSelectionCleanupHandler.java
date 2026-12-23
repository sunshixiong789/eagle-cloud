package com.eagle.auth.core.infrastructure.event;

import com.eagle.auth.core.domain.event.AccountDeletedEvent;
import com.eagle.auth.core.infrastructure.security.TenantSelectionStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** 账号注销提交前在同一事务内清理其持久化的默认租户选择，避免遗留孤儿映射。 */
@Component
@RequiredArgsConstructor
class TenantSelectionCleanupHandler {

    private final TenantSelectionStore selections;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onAccountDeleted(AccountDeletedEvent event) {
        selections.delete(event.accountId());
    }
}
