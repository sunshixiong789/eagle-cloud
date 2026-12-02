package com.eagle.system.userrole.domain.port;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface AccountQueryPort {

    AccountSnapshot findByUsername(String username);

    List<AccountSnapshot> findAccounts(Set<Long> accountIds);

    long countAccounts();

    boolean isOnline(Long accountId);

    Optional<AccountBlacklistSnapshot> findBlacklist(Long accountId);
}
