package com.eagle.system.userrole.interfaces.controller.internal;

import com.eagle.system.userrole.application.service.AccountEventApplicationService;
import com.eagle.system.userrole.application.event.AccountDeletedMessage;
import com.eagle.system.userrole.application.event.AccountRegisteredMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * User 内部同步端点（受 OAuth2 {@code users.sync} scope 保护的显式内部用户同步/运维补偿接口）。
 *
 * <p>常规账号生命周期同步由 RabbitMQ {@code eagle_auth_events} 异步事件驱动；
 * 本端点仅保留用于显式内部补偿与端到端同步校验，与 MQ 消费共用账号生命周期状态，
 * 避免已删除的账号被迟到的注册事件重建。
 *
 * @author sunshixiong
 */
@Slf4j
@RestController
@RequestMapping("/internal/users")
@RequiredArgsConstructor
public class UserInternalController {

    private final AccountEventApplicationService accountEventService;

    /**
     * 从 Account 注册负载显式同步创建 User。
     *
     * <p>body 字段对齐 {@link AccountRegisteredMessage}，与 MQ 消息体保持同构。
     *
     * @param message 与账号注册事件消息体同构的负载
     */
    @PostMapping("/from-account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void syncFromAccount(@RequestBody AccountRegisteredMessage message) {
        log.info("internal sync user, accountId={}, username={}",
                message.getAccountId(), message.getUsername());
        accountEventService.onAccountRegistered(message);
    }

    /**
     * 按 accountId 显式同步删除 User。
     */
    @DeleteMapping("/from-account/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteByAccountId(@PathVariable Long accountId) {
        log.info("internal delete user, accountId={}", accountId);
        AccountDeletedMessage message = new AccountDeletedMessage();
        message.setAccountId(accountId);
        accountEventService.onAccountDeleted(message);
    }
}
