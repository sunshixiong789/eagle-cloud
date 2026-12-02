package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.config.AdminProperties;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.valueobject.ProfileHints;
import com.eagle.auth.core.domain.repository.AccountRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * 管理员账号初始化器
 * <p>
 * 应用启动时自动创建初始管理员账号:
 * <ul>
 *   <li>使用配置的管理员信息创建账号</li>
 *   <li>升级已有账号时，通过初始化密码确认其管理员身份</li>
 * </ul>
 *
 * @author sunshixiong
 */
@Component
@RequiredArgsConstructor
public class AdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminInitializer.class);

    private final AccountRepository accountRepository;
    private final PasswordEncoder passwordEncoder;
    private final AdminProperties adminProperties;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void run(ApplicationArguments args) {
        String username = adminProperties.getUsername();
        String password = Objects.requireNonNull(adminProperties.getPassword(), "管理员密码未完成配置绑定");

        accountRepository.findByUsername(username).ifPresentOrElse(
                account -> recognizeExistingAdmin(account, password), () -> createAdmin(username, password));
    }

    private void createAdmin(String username, String password) {
        String encodedPassword = passwordEncoder.encode(password);
        String phone = adminProperties.getPhone();

        // 处理可选字段(空字符串转为 null)
        String email = adminProperties.getEmail().isBlank()
                ? null : adminProperties.getEmail();
        ProfileHints hints = new ProfileHints(null, null, email);

        // 创建管理员 Account (会触发 @PostPersist 发布 AccountRegisteredEvent)
        Account account = Account.create(
                username, encodedPassword,
                phone.isBlank() ? null : phone, hints);
        account.markBootstrapAdmin();

        Account saved = accountRepository.save(account);
        log.info("管理员账号初始化成功, username: {}, accountId: {}", username, saved.getId());
    }

    private void recognizeExistingAdmin(Account account, String password) {
        if (!account.isBootstrapAdmin() && !account.isPasswordLoginDisabled()
                && passwordEncoder.matches(password, account.getPassword())) {
            account.markBootstrapAdmin();
            accountRepository.save(account);
        }
    }
}
