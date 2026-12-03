package com.eagle.auth.core.infrastructure.event;

import com.eagle.auth.core.domain.event.AccountDeletedEvent;
import com.eagle.auth.core.domain.event.AccountPhoneChangedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.modulith.events.EventExternalizationConfiguration;

import static org.assertj.core.api.Assertions.assertThat;

class AccountEventExternalizationConfigurationTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(AccountEventExternalizationConfiguration.class);

    @Test
    void leavesModulithDefaultsInPlaceWhenPhoneExternalizationIsEnabled() {
        context.run(application -> assertThat(application).doesNotHaveBean(EventExternalizationConfiguration.class));
    }

    @Test
    void excludesOnlyNewPhoneEventsWhenPhoneExternalizationIsDisabled() {
        context.withPropertyValues("eagle.auth.events.phone-changed.externalization-enabled=false")
                .run(application -> {
                    var externalization = application.getBean(EventExternalizationConfiguration.class);
                    var deletion = new AccountDeletedEvent(42L);
                    assertThat(externalization.supports(new AccountPhoneChangedEvent(42L, "13900000000"))).isFalse();
                    assertThat(externalization.supports(deletion)).isTrue();
                    assertThat(externalization.determineTarget(deletion))
                            .isEqualTo(EventExternalizationConfiguration.defaults("com.eagle.auth").build()
                                    .determineTarget(deletion));
                });
    }
}
