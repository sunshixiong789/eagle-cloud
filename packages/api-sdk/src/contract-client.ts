import { httpClient, type RequestOptions } from '@eagle/core';
import type { AuthPaths, SystemPaths } from './contract-types';

type HttpMethodKey = 'get' | 'post' | 'put' | 'patch' | 'delete';

type PathsWithMethod<TPaths, M extends HttpMethodKey> = {
  [P in keyof TPaths]: TPaths[P] extends Record<M, infer Op>
    ? [Op] extends [never]
      ? never
      : [Op] extends [undefined]
        ? never
        : P
    : never;
}[keyof TPaths] &
  string;

type OperationOf<TPaths, P extends keyof TPaths, M extends HttpMethodKey> =
  TPaths[P] extends Record<M, infer Op> ? NonNullable<Op> : never;

type PathParamsOf<Op> = Op extends { parameters: { path?: infer PathParams } }
  ? [NonNullable<PathParams>] extends [never]
    ? never
    : NonNullable<PathParams> extends Record<string, unknown>
      ? NonNullable<PathParams>
      : never
  : never;

type QueryParamsOf<Op> = Op extends { parameters: { query?: infer QueryParams } }
  ? [NonNullable<QueryParams>] extends [never]
    ? never
    : NonNullable<QueryParams>
  : never;

type JsonBodyOf<Op> = Op extends { requestBody?: infer RB }
  ? [NonNullable<RB>] extends [never]
    ? never
    : NonNullable<RB> extends { content: { 'application/json': infer Body } }
      ? Body
      : never
  : never;

type ExtractMediaContent<R> = R extends { content: { 'application/json': infer T } }
  ? T
  : R extends { content: { '*/*': infer T } }
    ? T
    : R extends { content: Record<string, infer T> }
      ? T
      : undefined;

type SuccessResponseOf<Op> = Op extends { responses: infer Responses }
  ? 200 extends keyof Responses
    ? ExtractMediaContent<Responses[200]>
    : 201 extends keyof Responses
      ? ExtractMediaContent<Responses[201]>
      : 202 extends keyof Responses
        ? ExtractMediaContent<Responses[202]>
        : 204 extends keyof Responses
          ? undefined
          : unknown
  : unknown;

type BaseContractOptions = Omit<RequestOptions, 'method' | 'body' | 'params'>;

type PathOption<Op> = [PathParamsOf<Op>] extends [never]
  ? { path?: undefined }
  : { path: PathParamsOf<Op> };

type QueryOption<Op> = [QueryParamsOf<Op>] extends [never]
  ? { query?: RequestOptions['params'] }
  : { query?: QueryParamsOf<Op> | RequestOptions['params'] };

type BodyOption<Op> = [JsonBodyOf<Op>] extends [never]
  ? { body?: unknown }
  : { body: JsonBodyOf<Op> };

export type ContractRequestOptions<Op> = BaseContractOptions &
  PathOption<Op> &
  QueryOption<Op> &
  BodyOption<Op>;

export interface ContractClientConfig {
  /** 统一网关路由前缀，例如 `'/system'` */
  basePath?: string;
  /** 动态路径解析器（适用于 auth-service 等同时含直通路径与前缀路径的服务） */
  resolvePath?: (rawPath: string) => string;
}

const AUTH_DIRECT_PREFIXES = ['/accounts', '/sms', '/oauth2', '/login', '/userinfo', '/connect'];

function interpolatePath(template: string, pathParams?: Record<string, unknown>): string {
  if (!pathParams) {
    return template;
  }
  return template.replace(/\{([^}]+)\}/g, (_match, key: string) => {
    const val = pathParams[key];
    if (val === undefined || val === null) {
      throw new Error(`Missing required OpenAPI path parameter "${key}" for "${template}"`);
    }
    return encodeURIComponent(String(val));
  });
}

function buildResolvedPath(rawPath: string, config: ContractClientConfig): string {
  if (config.resolvePath) {
    return config.resolvePath(rawPath);
  }
  const prefix = (config.basePath ?? '').replace(/\/$/, '');
  const normalized = rawPath.startsWith('/') ? rawPath : `/${rawPath}`;
  return `${prefix}${normalized}`;
}

/**
 * 基于 `@eagle/core` `httpClient` 的强类型 OpenAPI 契约客户端：
 * - 编译期强制校验路径模板、HTTP 方法、Path 参数、Query 参数、请求体与响应类型
 * - 完整继承 `httpClient` 的 PKCE 401 刷新锁、W3C `traceparent`、`Accept-Language`、
 *   `Idempotency-Key`、`X-Tenant-Id` 安全红线与 `Deprecation` 遥测
 */
export function createContractClient<TPaths>(config: ContractClientConfig = {}) {
  function invoke<P extends keyof TPaths & string, M extends HttpMethodKey>(
    method: M,
    template: P,
    options?: ContractRequestOptions<OperationOf<TPaths, P, M>>,
  ): Promise<SuccessResponseOf<OperationOf<TPaths, P, M>>> {
    const {
      path: pathParams,
      query,
      body,
      ...rest
    } = (options ?? {}) as BaseContractOptions & {
      path?: Record<string, unknown>;
      query?: RequestOptions['params'];
      body?: unknown;
    };
    const interpolated = interpolatePath(template, pathParams);
    const fullPath = buildResolvedPath(interpolated, config);
    return httpClient.request<SuccessResponseOf<OperationOf<TPaths, P, M>>>(fullPath, {
      ...rest,
      method: method.toUpperCase(),
      params: query,
      body,
    });
  }

  return {
    get<P extends PathsWithMethod<TPaths, 'get'>>(
      path: P,
      options?: ContractRequestOptions<OperationOf<TPaths, P, 'get'>>,
    ): Promise<SuccessResponseOf<OperationOf<TPaths, P, 'get'>>> {
      return invoke('get', path, options);
    },

    post<P extends PathsWithMethod<TPaths, 'post'>>(
      path: P,
      options?: ContractRequestOptions<OperationOf<TPaths, P, 'post'>>,
    ): Promise<SuccessResponseOf<OperationOf<TPaths, P, 'post'>>> {
      return invoke('post', path, options);
    },

    put<P extends PathsWithMethod<TPaths, 'put'>>(
      path: P,
      options?: ContractRequestOptions<OperationOf<TPaths, P, 'put'>>,
    ): Promise<SuccessResponseOf<OperationOf<TPaths, P, 'put'>>> {
      return invoke('put', path, options);
    },

    patch<P extends PathsWithMethod<TPaths, 'patch'>>(
      path: P,
      options?: ContractRequestOptions<OperationOf<TPaths, P, 'patch'>>,
    ): Promise<SuccessResponseOf<OperationOf<TPaths, P, 'patch'>>> {
      return invoke('patch', path, options);
    },

    delete<P extends PathsWithMethod<TPaths, 'delete'>>(
      path: P,
      options?: ContractRequestOptions<OperationOf<TPaths, P, 'delete'>>,
    ): Promise<SuccessResponseOf<OperationOf<TPaths, P, 'delete'>>> {
      return invoke('delete', path, options);
    },
  };
}

/** 强类型 `eagle-system-service` OpenAPI 契约客户端（自动附加 `/system` 网关前缀） */
export const systemContractClient = createContractClient<SystemPaths>({
  basePath: '/system',
});

/** 强类型 `eagle-auth-service` OpenAPI 契约客户端（自动区分直通路径与 `/auth` 前缀） */
export const authContractClient = createContractClient<AuthPaths>({
  resolvePath(rawPath) {
    const normalized = rawPath.startsWith('/') ? rawPath : `/${rawPath}`;
    if (AUTH_DIRECT_PREFIXES.some((p) => normalized === p || normalized.startsWith(`${p}/`))) {
      return normalized;
    }
    return `/auth${normalized}`;
  },
});
