import { httpClient } from '@eagle/core';

export interface CreateAccountRequest {
  username: string;
  password: string;
  phone?: string;
  nickname?: string;
  name?: string;
  email?: string;
}

export interface FreezeAccountRequest {
  reason: string;
  freezeUntil?: string;
  remark?: string;
}

/**
 * 认证账号凭据接口（严格对齐 eagle-auth-service AccountController `/accounts`）
 */
export const accountApi = {
  /** POST /accounts（管理员创建认证账号，自动经 Outbox 同步用户档案至 System） */
  createAccount(payload: CreateAccountRequest): Promise<{ accountId: number }> {
    return httpClient.post<{ accountId: number }>('/accounts', payload);
  },

  /** PUT /accounts/{accountId}/password */
  async changePassword(accountId: number | string, newPassword: string): Promise<void> {
    await httpClient.put<void>(`/accounts/${accountId}/password`, { newPassword });
  },

  /** PUT /accounts/{accountId}/phone */
  async changePhone(accountId: number | string, phone: string, code: string): Promise<void> {
    await httpClient.put<void>(`/accounts/${accountId}/phone`, { phone, code });
  },

  /** PATCH /accounts/{accountId}/freeze */
  async freezeAccount(accountId: number, payload: FreezeAccountRequest): Promise<void> {
    await httpClient.patch<void>(`/accounts/${accountId}/freeze`, payload);
  },

  /** PATCH /accounts/{accountId}/unfreeze */
  async unfreezeAccount(accountId: number): Promise<void> {
    await httpClient.patch<void>(`/accounts/${accountId}/unfreeze`);
  },
};
