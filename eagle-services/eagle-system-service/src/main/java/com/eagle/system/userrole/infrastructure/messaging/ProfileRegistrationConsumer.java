package com.eagle.system.userrole.infrastructure.messaging;

import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.system.userrole.application.service.AccountEventApplicationService;
import org.springframework.stereotype.Component;

/** 只订阅受限建档通道，复用注册消息的生命周期锁与首次写入语义。 */
@Component
final class ProfileRegistrationConsumer extends AccountRegisteredConsumer {

    static final String PROFILE_TOPIC = "eagle_system_profiles";

    ProfileRegistrationConsumer(AmqpProperties props, AccountEventApplicationService service) {
        super(props, service);
    }

    @Override
    protected String getTopic() {
        return PROFILE_TOPIC;
    }
}
