package com.eagle.auth.core.application.service;

import com.eagle.auth.core.domain.port.ClientContextPort;
import com.eagle.auth.core.domain.port.SmsRateLimitPort;
import com.eagle.auth.core.domain.service.SmsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 短信发送应用服务。
 *
 * <p>承载「发送验证码」用例的编排：先过 {@link SmsRateLimitPort} 的 IP 级频控，
 * 再走 {@link SmsService} 内部按 phone 的 60 秒频控——两道闸门共同防止同一 IP
 * 用大量手机号刷发短信。
 *
 * <p>频控与客户端 IP 通过领域端口接入，Controller 只做入参校验，不直接触碰。
 *
 * @author sunshixiong
 */
@Service
@RequiredArgsConstructor
public class SmsApplicationService {

    private final SmsService smsService;
    private final AccountApplicationService accountApplicationService;
    private final SmsRateLimitPort smsRateLimitPort;
    private final ClientContextPort clientContextPort;

    /**
     * 发送登录 / 注册验证码。
     */
    public void sendCode(String phone) {
        smsRateLimitPort.checkAndIncrement(clientContextPort.currentClientIp());
        smsService.sendCode(phone);
    }

    /**
     * 发送找回密码验证码（手机号未绑定账号时由下游抛出 PHONE_NOT_BOUND）。
     */
    public void sendResetCode(String phone) {
        smsRateLimitPort.checkAndIncrement(clientContextPort.currentClientIp());
        accountApplicationService.sendResetCode(phone);
    }
}
