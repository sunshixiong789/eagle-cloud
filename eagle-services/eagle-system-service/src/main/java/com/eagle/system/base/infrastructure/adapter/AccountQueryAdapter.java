package com.eagle.system.base.infrastructure.adapter;

import com.eagle.system.base.infrastructure.remote.AuthAccountClient;
import com.eagle.system.base.infrastructure.remote.AuthClientFacade;
import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.Set;

@Component
@RequiredArgsConstructor
class AccountQueryAdapter implements AccountQueryPort {

    private final AuthAccountClient accountClient;
    private final AuthClientFacade auth;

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
}
