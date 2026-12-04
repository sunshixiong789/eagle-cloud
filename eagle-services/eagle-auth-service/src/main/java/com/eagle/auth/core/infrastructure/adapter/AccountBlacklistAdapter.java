package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.auth.core.domain.port.AccountBlacklistInfo;
import com.eagle.auth.core.domain.port.AccountBlacklistPort;
import com.eagle.auth.core.domain.repository.BlacklistRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@link AccountBlacklistPort} 的 JPA 实现。
 */
@Component
@RequiredArgsConstructor
public class AccountBlacklistAdapter implements AccountBlacklistPort {

    private final BlacklistRepository blacklistRepository;

    @Override
    public Optional<AccountBlacklistInfo> findAccountBlacklist(Long accountId) {
        if (accountId == null) {
            return Optional.empty();
        }
        return blacklistRepository
                .findByTypeAndValue(BlacklistType.ACCOUNT_ID, accountId.toString())
                .filter(blacklist -> !blacklist.isExpired(LocalDateTime.now()))
                .map(blacklist -> new AccountBlacklistInfo(blacklist.getId(), blacklist.getValue()));
    }

    @Override
    public List<AccountBlacklistInfo> findAccountBlacklists(Set<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return List.of();
        }
        Set<String> values = accountIds.stream()
                .map(String::valueOf)
                .collect(Collectors.toSet());
        LocalDateTime now = LocalDateTime.now();
        return blacklistRepository.findByTypeAndValueIn(BlacklistType.ACCOUNT_ID, values).stream()
                .filter(blacklist -> !blacklist.isExpired(now))
                .map(blacklist -> new AccountBlacklistInfo(blacklist.getId(), blacklist.getValue()))
                .toList();
    }
}
