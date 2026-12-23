package com.eagle.auth.core.application.service;

import com.eagle.audit.annotation.AuditLog;
import com.eagle.common.exception.codes.DataErrorCode;
import com.eagle.auth.core.application.command.FreezeAccountCommand;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.AccountStatus;
import com.eagle.auth.core.domain.model.valueobject.ProfileHints;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.auth.core.domain.service.SmsService;
import com.eagle.auth.core.config.AdminProperties;
import com.eagle.auth.core.application.support.BlacklistChecker;
import com.eagle.auth.core.domain.port.ClientContextPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 账号应用服务。
 *
 * <p>管理 Account 聚合根的完整生命周期。所有认证凭据操作（注册、密码、冻结、删除）
 * 在此处完成，不暴露 AccountRepository 给其他模块。
 *
 * @author sunshixiong
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountApplicationService {

    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    private final AccountRepository accountRepository;
    private final PasswordEncoder passwordEncoder;
    private final SmsService smsService;
    private final AdminProperties adminProperties;
    private final BlacklistChecker blacklistChecker;
    private final ClientContextPort clientContextPort;

    /**
     * 短信验证码 Web 登录：校验手机号格式和验证码后查找已绑定账号。
     *
     * <p>校验失败抛出 {@link com.eagle.common.exception.DomainException}，由全局异常处理。
     */
    @Transactional(readOnly = true)
    public Account authenticateBySmsCode(String phone, String code) {
        if (phone == null || !PHONE_PATTERN.matcher(phone).matches()) {
            throw DataErrorCode.INVALID_PHONE_FORMAT.toDomainException();
        }
        blacklistChecker.checkLogin(null, phone, clientContextPort.currentClientIp(), null);
        if (!smsService.verifyCode(phone, code)) {
            throw AuthErrorCode.SMS_CODE_INVALID.toDomainException();
        }
        Account account = findByPhone(phone).orElseThrow(AuthErrorCode.SMS_CODE_INVALID::toDomainException);
        blacklistChecker.checkAccount(account.getId());
        if (account.getStatus() == AccountStatus.FROZEN) {
            throw AuthErrorCode.ACCOUNT_FROZEN.toDomainException();
        }
        return account;
    }

    /**
     * 用户自主注册。
     *
     * <p>黑名单校验（IP / 手机号 / 邮箱）属于本用例的一部分，故在此处而非 Controller 中执行；
     * 管理员创建账号走 {@link #createAccount} 不做此校验。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long register(String username, String rawPassword, @Nullable String phone,
                         @Nullable String email, @Nullable String nickname) {
        blacklistChecker.checkRegister(phone, email, clientContextPort.currentClientIp());
        return createAccountInternal(username, rawPassword, phone, nickname, null, email);
    }

    /**
     * 管理员创建账号。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long createAccount(String username, String rawPassword, @Nullable String phone,
                              @Nullable String nickname, @Nullable String name, @Nullable String email) {
        return createAccountInternal(username, rawPassword, phone, nickname, name, email);
    }

    private Long createAccountInternal(String username, String rawPassword, @Nullable String phone,
                                       @Nullable String nickname, @Nullable String name, @Nullable String email) {
        if (username != null && username.equalsIgnoreCase(adminProperties.getUsername())) {
            throw AuthErrorCode.ACCOUNT_ALREADY_EXISTS.toConflictException();
        }
        if (accountRepository.findByUsername(username).isPresent()) {
            throw AuthErrorCode.ACCOUNT_ALREADY_EXISTS.toConflictException();
        }
        if (phone != null && !phone.isBlank()) {
            if (!PHONE_PATTERN.matcher(phone).matches()) {
                throw DataErrorCode.INVALID_PHONE_FORMAT.toDomainException();
            }
            accountRepository.findByPhone(phone).ifPresent(a -> {
                throw AuthErrorCode.PHONE_ALREADY_BOUND.toConflictException();
            });
        }
        ProfileHints hints = new ProfileHints(nickname, null, email, name);
        Account account = Account.create(
                username, passwordEncoder.encode(rawPassword), phone, hints);
        return accountRepository.save(account).getId();
    }

    /**
     * 修改密码。
     *
     * <p>仅限账号本人调用（Controller 层 {@code #accountId == authentication.principal.id} 控制），
     * 管理员账号本人也可修改自己的密码，因此此处不再做管理员保护。
     */
    @AuditLog(module = "账号管理", action = "修改密码", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(Long accountId, String rawNewPassword) {
        Account account = findAccountById(accountId);
        account.changePassword(passwordEncoder.encode(rawNewPassword));
        accountRepository.save(account);
    }

    /**
     * 冻结账号（管理员显式触发）。
     */
    @AuditLog(module = "账号管理", action = "冻结账号", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public void freezeAccount(Long accountId, FreezeAccountCommand cmd) {
        Account account = findAccountById(accountId);
        ensureNotAdminAccount(account);
        account.freezeByAdmin(cmd.operatorId(), cmd.operatorName(),
                cmd.reason(), cmd.freezeUntil(), cmd.remark());
        accountRepository.save(account);
    }

    /**
     * 解冻账号（管理员显式触发）。
     */
    @AuditLog(module = "账号管理", action = "解冻账号", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public void unfreezeAccount(Long accountId, @Nullable Long operatorId, String operatorName) {
        Account account = findAccountById(accountId);
        ensureNotAdminAccount(account);
        account.unfreeze(operatorId, operatorName);
        accountRepository.save(account);
    }

    /**
     * 删除账号（发布 AccountDeletedEvent，system 域异步级联删除 User）。
     *
     * <p>使用 {@link AccountRepository#delete} 配合 Spring Data 的 {@code @DomainEvents}
     * 机制：聚合根上注册的事件在删除事务提交后自动发布，无需手工 save。
     */
    @AuditLog(module = "账号管理", action = "删除账号", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public void deleteAccount(Long accountId) {
        Account account = findAccountById(accountId);
        ensureNotAdminAccount(account);
        account.publishDeletedEvent();
        accountRepository.delete(account);
    }

    @Transactional(readOnly = true)
    public Optional<Account> findByPhone(String phone) {
        return accountRepository.findByPhone(phone);
    }

    /**
     * 以已验证的 Apple subject 登录，首次登录创建独立账号。
     */
    @Transactional(rollbackFor = Exception.class)
    public Account findOrCreateAppleAccount(String subject, @Nullable String email, @Nullable String fullName,
                                           String encryptedRefreshToken) {
        return accountRepository.findByAppleBindingSubject(subject)
                .map(account -> {
                    account.rotateAppleRefreshToken(subject, encryptedRefreshToken);
                    return accountRepository.save(account);
                })
                .orElseGet(() -> accountRepository.save(
                        Account.createFromApple(subject, email, fullName, encryptedRefreshToken)));
    }

    /**
     * 通过短信验证码重置密码（忘记密码场景，未认证）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void resetPasswordByPhone(String phone, String code, String rawNewPassword) {
        if (!smsService.verifyCode(phone, code)) {
            throw AuthErrorCode.SMS_CODE_INVALID.toDomainException();
        }
        Account account = accountRepository.findByPhone(phone)
                .orElseThrow(AuthErrorCode.PHONE_NOT_BOUND::toNotFoundException);
        if (account.getStatus() == AccountStatus.FROZEN) {
            throw AuthErrorCode.ACCOUNT_FROZEN.toDomainException();
        }
        account.changePassword(passwordEncoder.encode(rawNewPassword));
        accountRepository.save(account);
    }

    /**
     * 为当前账号绑定经验证且尚未被其他账号使用的手机号。
     */
    @Transactional(rollbackFor = Exception.class)
    public void bindPhone(Long accountId, String phone, String code) {
        if (!smsService.verifyCode(phone, code)) {
            throw AuthErrorCode.SMS_CODE_INVALID.toDomainException();
        }
        Account account = findAccountById(accountId);
        if (account.getStatus() == AccountStatus.FROZEN) {
            throw AuthErrorCode.ACCOUNT_FROZEN.toDomainException();
        }

        accountRepository.findByPhone(phone).ifPresent(existing -> {
            if (!existing.getId().equals(accountId)) {
                throw AuthErrorCode.PHONE_ALREADY_BOUND.toConflictException();
            }
        });

        account.bindPhone(phone);
        savePhoneWithUniquenessGuard(account);
    }

    /**
     * 修改手机号（App 用户自助改号，已认证）。
     *
     * <p>校验顺序：新号验证码 → 新号唯一性 → 账号状态 → 与当前号是否不同。
     * 成功后由聚合根注册 {@code AccountPhoneChangedEvent}，AFTER_COMMIT 异步广播。
     */
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "账号管理", action = "修改手机号", logArgs = false)
    public void changePhone(Long accountId, String phone, String code) {
        if (!smsService.verifyCode(phone, code)) {
            throw AuthErrorCode.SMS_CODE_INVALID.toDomainException();
        }
        accountRepository.findByPhone(phone).ifPresent(existing -> {
            if (!existing.getId().equals(accountId)) {
                throw AuthErrorCode.PHONE_ALREADY_BOUND.toConflictException();
            }
        });
        Account account = findAccountById(accountId);
        account.changePhone(phone);
        savePhoneWithUniquenessGuard(account);
    }

    /**
     * 保存账号并把手机号唯一约束冲突翻译为业务异常。
     *
     * <p>{@code findByPhone} 预检与 {@code save} 之间存在 TOCTOU 竞态：并发把不同账号改/绑到
     * 同一手机号时两个请求可能都通过预检。最终一致性由数据库唯一索引 {@code idx_account_phone}
     * 兜底，这里把底层 {@link DataIntegrityViolationException} 翻译成
     * {@link AuthErrorCode#PHONE_ALREADY_BOUND}（409），避免裸 500。
     */
    private void savePhoneWithUniquenessGuard(Account account) {
        try {
            accountRepository.save(account);
        } catch (DataIntegrityViolationException ex) {
            // 唯一约束冲突属可预期的并发结果，仅记录 accountId（不记手机号），翻译为冲突异常。
            log.warn("phone uniqueness violation on save, accountId={}", account.getId(), ex);
            throw AuthErrorCode.PHONE_ALREADY_BOUND.toConflictException();
        }
    }

    /**
     * 发送找回密码验证码（验证手机号已绑定账号后发送）。
     */
    @Transactional(readOnly = true)
    public void sendResetCode(String phone) {
        accountRepository.findByPhone(phone)
                .orElseThrow(AuthErrorCode.PHONE_NOT_BOUND::toNotFoundException);
        smsService.sendCode(phone);
    }

    private Account findAccountById(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(AuthErrorCode.ACCOUNT_NOT_FOUND::toNotFoundException);
    }

    private void ensureNotAdminAccount(Account account) {
        String adminUsername = adminProperties.getUsername();
        if (adminUsername != null && adminUsername.equalsIgnoreCase(account.getUsername())) {
            throw AuthErrorCode.ADMIN_ACCOUNT_PROTECTED.toDomainException();
        }
    }
}
