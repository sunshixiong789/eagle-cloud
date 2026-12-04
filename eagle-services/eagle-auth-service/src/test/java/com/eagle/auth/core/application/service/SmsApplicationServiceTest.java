package com.eagle.auth.core.application.service;

import com.eagle.auth.core.domain.port.ClientContextPort;
import com.eagle.auth.core.domain.port.SmsRateLimitPort;
import com.eagle.auth.core.domain.service.SmsService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SmsApplicationService")
class SmsApplicationServiceTest {

    @Mock
    private SmsService smsService;

    @Mock
    private AccountApplicationService accountApplicationService;

    @Mock
    private SmsRateLimitPort smsRateLimitPort;

    @Mock
    private ClientContextPort clientContextPort;

    @InjectMocks
    private SmsApplicationService service;

    @Test
    @DisplayName("sendCode 先按客户端 IP 做频控再发送验证码")
    void shouldRateLimitByClientIpBeforeSendingCode() {
        when(clientContextPort.currentClientIp()).thenReturn("10.0.0.1");

        service.sendCode("13800138000");

        InOrder order = Mockito.inOrder(smsRateLimitPort, smsService);
        order.verify(smsRateLimitPort).checkAndIncrement("10.0.0.1");
        order.verify(smsService).sendCode("13800138000");
    }

    @Test
    @DisplayName("sendResetCode 先按客户端 IP 做频控再委派账号服务发送重置码")
    void shouldRateLimitByClientIpBeforeSendingResetCode() {
        when(clientContextPort.currentClientIp()).thenReturn("10.0.0.2");

        service.sendResetCode("13800138000");

        InOrder order = Mockito.inOrder(smsRateLimitPort, accountApplicationService);
        order.verify(smsRateLimitPort).checkAndIncrement("10.0.0.2");
        order.verify(accountApplicationService).sendResetCode("13800138000");
    }
}
