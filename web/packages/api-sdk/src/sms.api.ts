import { httpClient } from '@eagle/core';

/**
 * 短信验证码公开接口（严格对齐 eagle-auth-service SmsController & AuthWebSecurityConfig）：
 * - POST /sms/code?phone=...（发送登录/通用验证码，permitAll，网关带 IP + 手机号双重限流）
 * - POST /sms/code/reset?phone=...（发送找回密码验证码，permitAll）
 */
export const smsApi = {
  /** POST /sms/code */
  async sendCode(phone: string): Promise<void> {
    await httpClient.post<void>('/sms/code', undefined, {
      params: { phone },
      skipAuth: true,
    });
  },

  /** POST /sms/code/reset */
  async sendResetCode(phone: string): Promise<void> {
    await httpClient.post<void>('/sms/code/reset', undefined, {
      params: { phone },
      skipAuth: true,
    });
  },
};
