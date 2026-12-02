package com.eagle.auth.core.application.service;

import com.eagle.auth.core.config.AdminProperties;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.repository.AccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 认证账号只读查询应用服务（供内部快照 API 等只读场景调用，避免 Controller 直接注入 Repository）。
 *
 * @author sunshixiong
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AccountQueryApplicationService {

    private final AccountRepository accountRepository;
    private final AdminProperties adminProperties;

    public Account getByUsername(String username) {
        return accountRepository.findByUsername(username)
                .orElseThrow(AuthErrorCode.ACCOUNT_NOT_FOUND::toNotFoundException);
    }

    public Account getById(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(AuthErrorCode.ACCOUNT_NOT_FOUND::toNotFoundException);
    }

    public List<Account> listByIdsSorted(Set<Long> accountIds) {
        return accountRepository.findAllById(accountIds).stream()
                .sorted(Comparator.comparing(Account::getId))
                .toList();
    }

    public List<Account> listByPhonesSorted(Set<String> phones) {
        return accountRepository.findByPhoneIn(phones).stream()
                .sorted(Comparator.comparing(Account::getId))
                .toList();
    }

    public long countNonAdminAccounts() {
        return accountRepository.countByUsernameNot(adminProperties.getUsername());
    }
}
