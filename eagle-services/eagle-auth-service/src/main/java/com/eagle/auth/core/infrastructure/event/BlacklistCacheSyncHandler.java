package com.eagle.auth.core.infrastructure.event;

import com.eagle.auth.core.domain.event.BlacklistAddedEvent;
import com.eagle.auth.core.domain.event.BlacklistRemovedEvent;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.auth.core.domain.repository.BlacklistRepository;
import com.eagle.auth.core.domain.port.BlacklistCacheStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 黑名单变更事件处理：同步 Redis 缓存 + 强制下线受影响账号。
 *
 * <p>加入黑名单时，除把 ({@code type}, {@code value}) 写入 {@link BlacklistCacheStore} 外，
 * 还会解析出受影响的 accountId，对其当前所有在线 JTI 调用
 * {@link OnlineUserPort#forceLogout(String)}，写入 token 黑名单，让
 * {@link com.eagle.auth.core.infrastructure.security.BlacklistAwareJwtDecoder}
 * 在下一次 JWT 校验时立即拒绝。
 *
 * @author sunshixiong
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BlacklistCacheSyncHandler {

    private final BlacklistCacheStore cacheStore;
    private final BlacklistRepository rules;
    private final OnlineUserPort onlineUserPort;
    private final AccountRepository accountRepository;

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public void onAdded(BlacklistAddedEvent event) {
        if (event.id().equals(syncCurrentRule(event.type(), event.value()))) {
            forceLogoutAffected(event.type(), event.value());
        }
    }

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRemoved(BlacklistRemovedEvent event) {
        syncCurrentRule(event.type(), event.value());
    }

    // 提交后的回调可能乱序。旧事件只能刷新当前规则，不应撤销新一轮会话。
    private @Nullable Long syncCurrentRule(BlacklistType type, String value) {
        var current = rules.findByTypeAndValue(type, value)
                .filter(rule -> !rule.isExpired(LocalDateTime.now()));
        if (current.isEmpty()) {
            cacheStore.remove(type, value);
            return null;
        }
        cacheStore.add(type, value);
        return current.get().getId();
    }

    /**
     * 根据黑名单类型解析出受影响的 accountId，并强制下线其全部在线会话。
     *
     * <p>IP / EMAIL 类型无法直接映射到单一账号，由 JWT 解码侧 + 后续登录拦截兜底，
     * 此处不做扫描型下线（避免 Redis SCAN 大锁）。
     */
    private void forceLogoutAffected(BlacklistType type, String value) {
        Long accountId = resolveAccountId(type, value);
        if (accountId == null) {
            return;
        }
        List<String> jtis = onlineUserPort.listJtisByAccount(accountId);
        if (jtis.isEmpty()) {
            return;
        }
        AccountSecurityEventHandler.revokeSessions(onlineUserPort, jtis);
        log.info("blacklist forced logout: accountId={}, sessionCount={}, type={}",
                accountId, jtis.size(), type);
    }

    private @Nullable Long resolveAccountId(BlacklistType type, String value) {
        return switch (type) {
            case ACCOUNT_ID -> parseLong(value);
            case PHONE -> accountRepository.findByPhone(value).map(Account::getId).orElse(null);
            case OPENID -> accountRepository.findByWechatBindingOpenid(value)
                    .or(() -> accountRepository.findByWechatBindingUnionid(value))
                    .or(() -> accountRepository.findByWechatBindingWebOpenid(value))
                    .or(() -> accountRepository.findByWechatBindingMpOpenid(value))
                    .map(Account::getId).orElse(null);
            case APPLE_SUBJECT -> accountRepository.findByAppleBindingSubject(value)
                    .map(Account::getId).orElse(null);
            case EMAIL, IP, TAOBAO_OPENID -> null;
        };
    }

    private static @Nullable Long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
