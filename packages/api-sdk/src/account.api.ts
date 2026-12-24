import { authContractClient } from './contract-client';
import type { AuthSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：com.eagle.auth.core.interfaces.dto.request.CreateAccountRequest */
export type CreateAccountRequest = AuthSchemas['CreateAccountRequest'];

/** 派生自 OpenAPI 契约：com.eagle.auth.core.interfaces.dto.request.FreezeAccountRequest */
export type FreezeAccountRequest = AuthSchemas['FreezeAccountRequest'];

/** 派生自 OpenAPI 契约：com.eagle.auth.core.interfaces.dto.request.ChangePasswordRequest */
export type ChangePasswordRequest = AuthSchemas['ChangePasswordRequest'];

/** 派生自 OpenAPI 契约：com.eagle.auth.core.interfaces.dto.request.ChangePhoneRequest */
export type ChangePhoneRequest = AuthSchemas['ChangePhoneRequest'];

/**
 * 认证账号凭据接口（严格对齐 eagle-auth-service AccountController `/accounts`）
 */
export const accountApi = {
  /** POST /accounts（管理员创建认证账号，自动经 Outbox 同步用户档案至 System） */
  async createAccount(payload: CreateAccountRequest): Promise<{ accountId: number }> {
    const res = await authContractClient.post('/accounts', { body: payload });
    return res as { accountId: number };
  },

  /** PUT /accounts/{accountId}/password */
  async changePassword(accountId: number | string, newPassword: string): Promise<void> {
    const payload: ChangePasswordRequest = { newPassword };
    await authContractClient.put('/accounts/{accountId}/password', {
      path: { accountId: Number(accountId) },
      body: payload,
    });
  },

  /** PUT /accounts/{accountId}/phone */
  async changePhone(accountId: number | string, phone: string, code: string): Promise<void> {
    const payload: ChangePhoneRequest = { phone, code };
    await authContractClient.put('/accounts/{accountId}/phone', {
      path: { accountId: Number(accountId) },
      body: payload,
    });
  },

  /** PATCH /accounts/{accountId}/freeze */
  async freezeAccount(accountId: number, payload: FreezeAccountRequest): Promise<void> {
    await authContractClient.patch('/accounts/{accountId}/freeze', {
      path: { accountId },
      body: payload,
    });
  },

  /** PATCH /accounts/{accountId}/unfreeze */
  async unfreezeAccount(accountId: number): Promise<void> {
    await authContractClient.patch('/accounts/{accountId}/unfreeze', {
      path: { accountId },
    });
  },
};
