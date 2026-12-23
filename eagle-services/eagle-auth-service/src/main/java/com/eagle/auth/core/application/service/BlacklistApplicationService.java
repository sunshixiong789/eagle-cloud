package com.eagle.auth.core.application.service;

import com.eagle.auth.core.application.support.BlacklistCacheReconciler;

import com.eagle.auth.core.application.command.AddBlacklistCommand;
import com.eagle.auth.core.application.command.BlacklistQuery;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.Blacklist;
import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.auth.core.domain.repository.BlacklistRepository;
import com.eagle.auth.core.config.AdminProperties;
import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.common.util.CacheLoadBudget;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 黑名单应用服务（全局，不区分租户）
 *
 * @author sunshixiong
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BlacklistApplicationService {

    private final BlacklistRepository repository;
    private final BlacklistCacheReconciler reconciler;
    private final AccountRepository accountRepository;
    private final AdminProperties adminProperties;
    private final CacheLoadBudget ruleLoads = new CacheLoadBudget(4);

    @Transactional(readOnly = true)
    public Page<Blacklist> queryBlacklist(BlacklistQuery query, Pageable pageable) {
        if (query.type() != null && query.value() != null && !query.value().isBlank()) {
            return repository.findByTypeAndValueContaining(query.type(), query.value(), pageable);
        }
        if (query.type() != null) {
            return repository.findByType(query.type(), pageable);
        }
        return repository.findAll(pageable);
    }

    @Transactional(rollbackFor = Exception.class)
    public Blacklist addToBlacklist(AddBlacklistCommand cmd) {
        ensureNotAdminAccountBlacklist(cmd);
        LocalDateTime now = LocalDateTime.now();
        if (cmd.expiresAt() != null && !cmd.expiresAt().isAfter(now)) {
            throw AuthErrorCode.ACCOUNT_FREEZE_UNTIL_INVALID.toDomainException();
        }
        repository.findByTypeAndValue(cmd.type(), cmd.value()).ifPresent(existing -> {
            if (!existing.isExpired(now)) {
                throw AuthErrorCode.BLACKLIST_DUPLICATE.toConflictException();
            }
            // 已过期但尚未被定时任务清理的条目直接移除后允许重新加黑。
            repository.delete(existing);
            repository.flush();
        });
        Blacklist blacklist = Blacklist.create(
                cmd.type(), cmd.value(), cmd.reason(), cmd.expiresAt(),
                cmd.operatorId(), cmd.operatorName());
        Blacklist saved = repository.save(blacklist);
        log.info("blacklist added: id={}, type={}",
                saved.getId(), saved.getType());
        return saved;
    }

    private void ensureNotAdminAccountBlacklist(AddBlacklistCommand cmd) {
        if (cmd.type() != BlacklistType.ACCOUNT_ID || cmd.value() == null || cmd.value().isBlank()) {
            return;
        }
        Long accountId;
        try {
            accountId = Long.valueOf(cmd.value());
        } catch (NumberFormatException ignored) {
            return;
        }
        Account account = accountRepository.findById(accountId).orElse(null);
        String adminUsername = adminProperties.getUsername();
        if (account != null && adminUsername != null
                && adminUsername.equalsIgnoreCase(account.getUsername())) {
            throw AuthErrorCode.ADMIN_ACCOUNT_PROTECTED.toDomainException();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void removeFromBlacklist(Long id) {
        Blacklist blacklist = repository.findById(id)
                .orElseThrow(AuthErrorCode.BLACKLIST_NOT_FOUND::toNotFoundException);
        blacklist.publishRemovedEvent();
        repository.save(blacklist);
        repository.deleteById(id);
        log.info("blacklist removed: id={}, type={}",
                id, blacklist.getType());
    }

    /**
     * 按唯一键核对当前规则。异步同步和预热都不能保证集合完整，缓存只用于差异修复。
     */
    public boolean isBlacklisted(BlacklistType type, String value) {
        boolean active;
        try {
            active = ruleLoads.load(() -> repository.findByTypeAndValue(type, value)
                    .filter(rule -> !rule.isExpired(LocalDateTime.now())).isPresent());
        } catch (DataAccessException | TransactionException ex) {
            log.warn("黑名单权威查询不可用 type={}, reason={}", type, ex.getClass().getSimpleName());
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
        }
        reconciler.reconcile(type, value, active);
        return active;
    }

    /**
     * 清理过期的黑名单条目（独立事务，每 5 分钟自动清理一次）。
     *
     * @return 被清理的条目数
     */
    @Scheduled(fixedDelay = 300_000L, initialDelay = 60_000L)
    @Transactional(rollbackFor = Exception.class)
    public int purgeExpired() {
        LocalDateTime now = LocalDateTime.now();
        Page<Blacklist> all = repository.findAll(org.springframework.data.domain.Pageable.unpaged());
        int removed = 0;
        for (Blacklist entry : all.getContent()) {
            if (entry.isExpired(now)) {
                entry.publishRemovedEvent();
                repository.delete(entry);
                removed++;
            }
        }
        if (removed > 0) {
            log.info("purged expired blacklist entries: count={}", removed);
        }
        return removed;
    }
}
