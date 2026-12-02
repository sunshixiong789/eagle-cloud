package com.eagle.auth.core.application.service;

import com.eagle.auth.core.config.AdminProperties;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.common.exception.NotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * {@link AccountQueryApplicationService} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AccountQueryApplicationService")
class AccountQueryApplicationServiceTest {

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private AdminProperties adminProperties;

    @Mock
    private Account account1;

    @Mock
    private Account account2;

    @InjectMocks
    private AccountQueryApplicationService service;

    @Test
    @DisplayName("按用户名或 ID 查询不到时抛出 NotFoundException")
    void shouldThrowNotFoundWhenMissing() {
        when(accountRepository.findByUsername("missing")).thenReturn(Optional.empty());
        when(accountRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getByUsername("missing"))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.getById(99L))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("批量按 ID 与手机号查询应按 accountId 升序返回，并统计非管理员账号数")
    void shouldSortBatchQueriesAndCountNonAdmin() {
        when(account1.getId()).thenReturn(1L);
        when(account2.getId()).thenReturn(2L);
        when(accountRepository.findAllById(Set.of(1L, 2L))).thenReturn(List.of(account2, account1));
        when(accountRepository.findByPhoneIn(Set.of("13800000001"))).thenReturn(List.of(account1));
        when(adminProperties.getUsername()).thenReturn("admin");
        when(accountRepository.countByUsernameNot("admin")).thenReturn(10L);

        assertThat(service.listByIdsSorted(Set.of(1L, 2L))).containsExactly(account1, account2);
        assertThat(service.listByPhonesSorted(Set.of("13800000001"))).containsExactly(account1);
        assertThat(service.countNonAdminAccounts()).isEqualTo(10L);
    }
}
