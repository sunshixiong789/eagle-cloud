package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import com.eagle.system.userrole.infrastructure.remote.AuthAccountClient;
import com.eagle.system.userrole.infrastructure.remote.UserRoleAuthClientFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "microservice", matchIfMissing = true)
@RequiredArgsConstructor
class AccountQueryAdapter implements AccountQueryPort {

    private final AuthAccountClient accountClient;
    private final UserRoleAuthClientFacade auth;

    @Override
    public AccountSnapshot findByUsername(String username) {
        return accountClient.findByUsername(username);
    }

    @Override
    public List<AccountSnapshot> findAccounts(Set<Long> accountIds) {
        return auth.findAccounts(accountIds);
    }

    @Override
    public long countAccounts() {
        return auth.countAccounts();
    }

    @Override
    public boolean isOnline(Long accountId) {
        return !auth.listJtisByAccount(accountId).isEmpty();
    }

    @Override
    public Optional<AccountBlacklistSnapshot> findBlacklist(Long accountId) {
        var response = auth.findBlacklistByAccountId(accountId);
        return response.getStatusCode().is2xxSuccessful() ? Optional.ofNullable(response.getBody()) : Optional.empty();
    }

    @Override
    public Set<Long> findOnlineAccountIds(Set<Long> accountIds) {
        return auth.findOnlineAccountIds(accountIds);
    }

    @Override
    public Map<Long, AccountBlacklistSnapshot> findBlacklists(Set<Long> accountIds) {
        List<AccountBlacklistSnapshot> snapshots = auth.findBlacklistsByAccountIds(accountIds);
        if (snapshots.isEmpty()) {
            return Map.of();
        }
        Map<Long, AccountBlacklistSnapshot> result = new LinkedHashMap<>();
        for (AccountBlacklistSnapshot snapshot : snapshots) {
            try {
                Long accountId = Long.valueOf(snapshot.value());
                result.putIfAbsent(accountId, snapshot);
            } catch (NumberFormatException ex) {
                log.warn("忽略非法账号黑名单 value={}, blacklistId={}", snapshot.value(), snapshot.id());
            }
        }
        return result;
    }
}
