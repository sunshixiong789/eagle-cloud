package com.eagle.monolith.bridge;

import com.eagle.auth.core.application.service.AccountQueryApplicationService;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.port.AccountBlacklistInfo;
import com.eagle.auth.core.domain.port.AccountBlacklistPort;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * {@link AccountQueryPort} 的单体进程内直调适配器。
 *
 * <p>直接委托认证域本地应用服务与端口，语义（含 {@code NotFoundException} 与黑名单映射）
 * 与远程 HTTP ACL 适配器保持一致。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LocalAccountQueryAdapter implements AccountQueryPort {

    private final AccountQueryApplicationService accountQueryService;
    private final OnlineUserPort onlineUserPort;
    private final AccountBlacklistPort accountBlacklistPort;

    @Override
    public AccountSnapshot findByUsername(String username) {
        return toSnapshot(accountQueryService.getByUsername(username));
    }

    @Override
    public List<AccountSnapshot> findAccounts(Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return List.of();
        }
        return accountQueryService.listByIdsSorted(accountIds).stream()
                .map(LocalAccountQueryAdapter::toSnapshot)
                .toList();
    }

    @Override
    public long countAccounts() {
        return accountQueryService.countNonAdminAccounts();
    }

    @Override
    public boolean isOnline(Long accountId) {
        return !onlineUserPort.listJtisByAccount(accountId).isEmpty();
    }

    @Override
    public Optional<AccountBlacklistSnapshot> findBlacklist(Long accountId) {
        return accountBlacklistPort.findAccountBlacklist(accountId)
                .map(info -> new AccountBlacklistSnapshot(info.id(), info.value()));
    }

    @Override
    public Set<Long> findOnlineAccountIds(Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return Set.of();
        }
        return onlineUserPort.findOnlineAccountIds(accountIds);
    }

    @Override
    public Map<Long, AccountBlacklistSnapshot> findBlacklists(Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return Map.of();
        }
        List<AccountBlacklistInfo> infos = accountBlacklistPort.findAccountBlacklists(accountIds);
        if (infos.isEmpty()) {
            return Map.of();
        }
        Map<Long, AccountBlacklistSnapshot> result = new LinkedHashMap<>();
        for (AccountBlacklistInfo info : infos) {
            try {
                Long accountId = Long.valueOf(info.value());
                result.putIfAbsent(accountId, new AccountBlacklistSnapshot(info.id(), info.value()));
            } catch (NumberFormatException ex) {
                log.warn("忽略非法账号黑名单 value={}, blacklistId={}", info.value(), info.id());
            }
        }
        return result;
    }

    private static AccountSnapshot toSnapshot(Account account) {
        return new AccountSnapshot(account.getId(), account.getUsername(), account.getPhone());
    }
}
