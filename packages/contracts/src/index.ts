import type { components as AuthComponents, paths as AuthPaths } from './generated/auth';
import type { components as SystemComponents, paths as SystemPaths } from './generated/system';

export type AuthSchemas = AuthComponents['schemas'];
export type SystemSchemas = SystemComponents['schemas'];
export * from './generated/error-codes';
export type { AuthComponents, AuthPaths, SystemComponents, SystemPaths };
