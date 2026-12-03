package com.eagle.auth.core.infrastructure.event;

import com.eagle.auth.core.domain.event.AccountPhoneChangedEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.modulith.events.EventExternalizationConfiguration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "eagle.auth.events.phone-changed.externalization-enabled", havingValue = "false")
class AccountEventExternalizationConfiguration {

    @Bean
    EventExternalizationConfiguration accountEventExternalization() {
        var defaults = EventExternalizationConfiguration.defaults("com.eagle.auth").build();
        return EventExternalizationConfiguration.externalizing()
                .select(event -> !(event instanceof AccountPhoneChangedEvent) && defaults.supports(event))
                .routeAll(defaults::determineTarget)
                .build();
    }
}
