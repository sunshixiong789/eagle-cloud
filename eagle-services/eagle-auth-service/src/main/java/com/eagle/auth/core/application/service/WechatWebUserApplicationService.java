package com.eagle.auth.core.application.service;

import com.eagle.auth.core.application.support.BlacklistChecker;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.AccountStatus;
import com.eagle.auth.core.domain.model.enums.WechatChannel;
import com.eagle.auth.core.domain.port.ClientContextPort;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.auth.core.domain.service.WechatWebService.WechatWebUserInfo;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 微信用户应用服务。
 *
 * <p>提供四渠道（小程序 / App / PC 扫码 / H5）统一的微信账号查找：
 * 本渠道 openid 优先，已验证的 unionid 用于识别同一微信主体。
 * 通过 {@link AccountRepository} 直接操作 auth 域的 Account 聚合根。
 *
 * @author sunshixiong
 */
@Service
@RequiredArgsConstructor
public class WechatWebUserApplicationService {

    private static final Logger log = LoggerFactory.getLogger(WechatWebUserApplicationService.class);

    private final AccountRepository accountRepository;
    private final BlacklistChecker blacklistChecker;
    private final ClientContextPort clientContextPort;

    /**
     * 四渠道统一查找微信账号（不创建）。
     *
     * <p>顺序：
     * <ol>
     *   <li>本渠道 openid 命中 → 返回（附带 unionid 时补写）</li>
     *   <li>unionid 命中 → 补绑本渠道 openid 后返回（跨渠道归并直登）</li>
     *   <li>都未命中 → empty</li>
     * </ol>
     *
     * @param channel 微信渠道
     * @param openid  本渠道 openid
     * @param unionid unionid（可空）
     * @return 命中的账号；未命中 empty
     */
    @Transactional(rollbackFor = Exception.class)
    public Optional<Account> findWechatAccount(WechatChannel channel,
                                               String openid, @org.jspecify.annotations.Nullable String unionid) {
        Optional<Account> byOpenid = findByChannelOpenid(channel, openid);
        if (byOpenid.isPresent()) {
            Account existing = byOpenid.get();
            // 历史数据可能缺 unionid，命中后补写
            if (unionid != null && !unionid.isBlank()) {
                bindChannelOpenid(existing, channel, openid, unionid);
                accountRepository.save(existing);
            }
            return Optional.of(existing);
        }

        if (unionid != null && !unionid.isBlank()) {
            Optional<Account> byUnionid = accountRepository.findByWechatBindingUnionid(unionid);
            if (byUnionid.isPresent()) {
                Account existing = byUnionid.get();
                bindChannelOpenid(existing, channel, openid, unionid);
                accountRepository.save(existing);
                log.info("微信登录：通过 unionid 归并账号, accountId: {}, channel: {}",
                        existing.getId(), channel);
                return Optional.of(existing);
            }
        }
        return Optional.empty();
    }

    @Transactional(rollbackFor = Exception.class)
    public Account findOrCreateWechatWebAccount(WechatWebUserInfo info) {
        blacklistChecker.checkWechat(info.openid(), clientContextPort.currentClientIp());
        Account account = findOrCreateWechatAccount(
                webChannelOf(info.channel()), info.openid(), info.unionid(), info.nickname(), info.avatar());
        blacklistChecker.checkAccount(account.getId());
        if (account.getStatus() == AccountStatus.FROZEN) {
            throw AuthErrorCode.ACCOUNT_FROZEN.toDomainException();
        }
        return account;
    }

    @Transactional(rollbackFor = Exception.class)
    public Account findOrCreateWechatAccount(WechatChannel channel, String openid,
                                             @org.jspecify.annotations.Nullable String unionid,
                                             @org.jspecify.annotations.Nullable String nickname,
                                             @org.jspecify.annotations.Nullable String avatar) {
        return findWechatAccount(channel, openid, unionid).orElseGet(() -> accountRepository.save(
                switch (channel) {
                    case MINI_PROGRAM -> Account.createFromWechat(openid, unionid);
                    case APP, PC -> Account.createFromWechatWeb(openid, unionid, nickname, avatar);
                    case H5 -> Account.createFromWechatH5(openid, unionid, nickname, avatar);
                }));
    }

    /**
     * Web 流程的字符串渠道转枚举（"app" / "pc" 属开放平台，其余按 H5 处理）。
     */
    public static WechatChannel webChannelOf(String channel) {
        return switch (channel) {
            case "app" -> WechatChannel.APP;
            case "pc" -> WechatChannel.PC;
            default -> WechatChannel.H5;
        };
    }

    private Optional<Account> findByChannelOpenid(WechatChannel channel, String openid) {
        return switch (channel) {
            case MINI_PROGRAM -> accountRepository.findByWechatBindingOpenid(openid);
            case APP, PC -> accountRepository.findByWechatBindingWebOpenid(openid);
            case H5 -> accountRepository.findByWechatBindingMpOpenid(openid);
        };
    }

    private void bindChannelOpenid(Account account, WechatChannel channel,
                                   String openid, String unionid) {
        switch (channel) {
            case MINI_PROGRAM -> account.bindWechat(openid, unionid);
            case APP, PC -> account.bindWechatWeb(openid, unionid);
            case H5 -> account.bindWechatH5(openid, unionid);
        }
    }
}
