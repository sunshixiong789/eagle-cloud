package com.eagle.system.userrole.infrastructure.event;

import com.eagle.common.util.LogMask;
import com.eagle.system.userrole.domain.event.UserCreatedEvent;
import com.eagle.system.userrole.domain.event.UserUpdatedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 用户本地领域事件处理器
 * <p>
 * 职责：监听本域产生的 User 相关事件，在事务提交后异步记录脱敏日志。
 * <p>
 * 来自 auth-service 的跨服务集成事件(AccountRegistered / AccountDeleted)
 * 改由 {@code AccountRegisteredConsumer} / {@code AccountDeletedConsumer}
 * 通过 RabbitMQ / AMQP 消费,业务逻辑下沉至 {@code AccountEventApplicationService}。
 *
 * @author sunshixiong
 */
@Slf4j
@Component
public class UserEventHandler {

    /**
     * 处理用户创建事件
     */
    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleUserCreated(UserCreatedEvent event) {
        log.info("用户创建事件: userId={}, username={}, phone={}, email={}",
                event.getUserId(), event.getUsername(), LogMask.phone(event.getPhone()), LogMask.email(event.getEmail()));
    }

    /**
     * 处理用户信息变更事件
     */
    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleUserUpdated(UserUpdatedEvent event) {
        log.info("用户信息变更事件: userId={}, username={}",
                event.getUserId(), event.getUsername());
    }
}
