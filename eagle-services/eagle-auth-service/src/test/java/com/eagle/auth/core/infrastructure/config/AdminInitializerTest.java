package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.config.AdminProperties;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.valueobject.ProfileHints;
import com.eagle.auth.core.domain.repository.AccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("启动时初始化管理员")
class AdminInitializerTest {

    private static final String USERNAME = "bootstrap-admin";
    private static final String PASSWORD = "fixture-password";
    private static final String ENCODED_PASSWORD = "encoded-fixture-password";

    @Mock
    private AccountRepository accountRepository;
    @Mock
    private PasswordEncoder passwordEncoder;

    private final AdminProperties properties = new AdminProperties();
    private AdminInitializer initializer;

    @BeforeEach
    void setUp() {
        properties.setUsername(USERNAME);
        properties.setPassword(PASSWORD);
        initializer = new AdminInitializer(accountRepository, passwordEncoder, properties);
    }

    @Test
    @DisplayName("首次启动应保存编码后的管理员密码与配置资料")
    void shouldCreateBootstrapAdminWhenAccountIsMissing() {
        properties.setPhone("13800138000");
        properties.setEmail("admin@example.test");
        when(passwordEncoder.encode(PASSWORD)).thenReturn(ENCODED_PASSWORD);
        when(accountRepository.save(any(Account.class))).thenAnswer(call -> call.getArgument(0));

        initializer.run(new DefaultApplicationArguments());

        var saved = ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).save(saved.capture());
        assertThat(saved.getValue().getUsername()).isEqualTo(USERNAME);
        assertThat(saved.getValue().getPassword()).isEqualTo(ENCODED_PASSWORD);
        assertThat(saved.getValue().getPhone()).isEqualTo(properties.getPhone());
        assertThat(saved.getValue().getProfileHints().email()).isEqualTo(properties.getEmail());
        assertThat(saved.getValue().isBootstrapAdmin()).isTrue();
    }

    @Test
    @DisplayName("未配置手机号和邮箱时应允许管理员初始化")
    void shouldAllowMissingOptionalContactDetails() {
        properties.setPhone(" ");
        properties.setEmail(" ");
        when(passwordEncoder.encode(PASSWORD)).thenReturn(ENCODED_PASSWORD);
        when(accountRepository.save(any(Account.class))).thenAnswer(call -> call.getArgument(0));

        initializer.run(new DefaultApplicationArguments());

        var saved = ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).save(saved.capture());
        assertThat(saved.getValue().getPhone()).isNull();
        assertThat(saved.getValue().getProfileHints().email()).isNull();
    }

    @Test
    @DisplayName("旧账号密码与初始化密码匹配时应识别为初始化管理员")
    void shouldRecognizeExistingAdminWhenPasswordMatches() {
        Account existing = givenExistingAccount(ENCODED_PASSWORD);
        when(passwordEncoder.matches(PASSWORD, ENCODED_PASSWORD)).thenReturn(true);

        initializer.run(new DefaultApplicationArguments());

        assertThat(existing.isBootstrapAdmin()).isTrue();
        verify(accountRepository).save(existing);
    }

    @Test
    @DisplayName("同名账号密码不匹配时应保留其原有身份")
    void shouldKeepExistingAccountWhenPasswordDoesNotMatch() {
        Account existing = givenExistingAccount(ENCODED_PASSWORD);

        initializer.run(new DefaultApplicationArguments());

        assertThat(existing.isBootstrapAdmin()).isFalse();
        verify(passwordEncoder).matches(PASSWORD, ENCODED_PASSWORD);
        verify(accountRepository, never()).save(any());
    }

    @Test
    @DisplayName("已标记的初始化管理员重复启动时应跳过密码校验与保存")
    void shouldSkipAlreadyRecognizedAdminOnRestart() {
        givenExistingAccount(ENCODED_PASSWORD).markBootstrapAdmin();

        initializer.run(new DefaultApplicationArguments());

        verifyNoInteractions(passwordEncoder);
        verify(accountRepository, never()).save(any());
    }

    @Test
    @DisplayName("禁用密码登录的同名账号不得识别为初始化管理员")
    void shouldKeepPasswordlessAccountUnprivileged() {
        Account existing = givenExistingAccount(Account.DISABLED_PASSWORD);

        initializer.run(new DefaultApplicationArguments());

        assertThat(existing.isBootstrapAdmin()).isFalse();
        verifyNoInteractions(passwordEncoder);
        verify(accountRepository, never()).save(any());
    }

    private Account givenExistingAccount(String password) {
        Account account = Account.create(USERNAME, password, null, ProfileHints.EMPTY);
        when(accountRepository.findByUsername(USERNAME)).thenReturn(Optional.of(account));
        return account;
    }
}
