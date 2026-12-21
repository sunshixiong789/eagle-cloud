package com.eagle.system.userrole.infrastructure.messaging;

import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.common.alert.AlertService;
import com.eagle.system.base.domain.port.DeadLetterStore;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** 建档死信保持原有受限路由，禁止转入通用账号交换机。 */
@Component
final class ProfileRegistrationDlqListener extends AccountRegisteredDlqListener {

    ProfileRegistrationDlqListener(AmqpProperties props, AlertService alerts, DeadLetterStore store, ObjectMapper mapper) {
        super(props, alerts, store, mapper);
    }

    @Override
    protected String getOriginalTopic() {
        return ProfileRegistrationConsumer.PROFILE_TOPIC;
    }
}
