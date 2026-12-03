package com.eagle.auth.core.infrastructure.event;

import com.eagle.auth.core.domain.event.AccountDeletedEvent;
import com.eagle.auth.core.domain.event.AccountPhoneChangedEvent;
import com.eagle.auth.core.domain.event.AccountRegisteredEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** 保留旧版本监听器 ID，使 event_publication 中尚未完成的记录仍可重放。 */
@Component
@RequiredArgsConstructor
class LegacyAccountPublicationListener {

    private static final String ORIGINAL = "com.eagle.auth.core.infrastructure.event.AuthIntegrationEventPublisher.";
    private static final String DOMAIN = "(com.eagle.auth.core.domain.event.";
    private final AuthIntegrationEventPublisher publisher;

    @ApplicationModuleListener(id = ORIGINAL + "onAccountRegistered" + DOMAIN + "AccountRegisteredEvent)",
            condition = "#a0.identity() == null")
    public void onAccountRegistered(AccountRegisteredEvent event) {
        publisher.onAccountRegistered(event);
    }

    @ApplicationModuleListener(id = ORIGINAL + "onAccountDeleted" + DOMAIN + "AccountDeletedEvent)",
            condition = "#a0.identity() == null")
    public void onAccountDeleted(AccountDeletedEvent event) {
        publisher.onAccountDeleted(event);
    }

    @ApplicationModuleListener(id = ORIGINAL + "onAccountPhoneChanged" + DOMAIN + "AccountPhoneChangedEvent)",
            condition = "#a0.identity() == null")
    public void onAccountPhoneChanged(AccountPhoneChangedEvent event) {
        publisher.onAccountPhoneChanged(event);
    }
}
