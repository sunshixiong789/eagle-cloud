import type { components as AuthComponents, paths as AuthPaths } from './generated/auth';
import type { components as SystemComponents, paths as SystemPaths } from './generated/system';

/** 后端 eagle-auth-service OpenAPI 契约 Schema 映射（离线生成，单一真源） */
export type AuthSchemas = AuthComponents['schemas'];

/** 后端 eagle-system-service OpenAPI 契约 Schema 映射（离线生成，单一真源） */
export type SystemSchemas = SystemComponents['schemas'];

export type { AuthPaths, SystemPaths };
