import { broadcastAuthSync } from './auth-sync';
import { consumePkceTransaction, preparePkceTransaction } from './pkce';
import { type TokenSnapshot, tokenStorage } from './token-storage';

export interface OAuthClientConfig {
  /** 网关基地址（用于 /oauth2/token 与 /oauth2/revoke；开发期走 Rsbuild proxy 时留空字符串 ''） */
  baseUrl: string;
  /** 浏览器顶层跳转地址（用于 /oauth2/authorize 与 /logout；开发期直连后端认证服务避免 /login 路由冲突） */
  authorizeBaseUrl?: string;
  /** 公开客户端 ID，默认与 eagle-auth-service 一致：eagleWeb */
  clientId: string;
  /** 授权码回调地址，默认 `${window.location.origin}/auth/callback` */
  redirectUri: string;
  /** OIDC RP-Initiated Logout 回跳地址，默认 `${window.location.origin}/login` */
  postLogoutRedirectUri: string;
  /** OIDC scopes，默认与 eagleWeb 一致 */
  scope: string;
}

export interface RawOAuthTokenResponse {
  access_token: string;
  refresh_token?: string;
  id_token?: string;
  token_type: string;
  expires_in: number;
  scope?: string;
}

export interface JwtPayloadClaims {
  sub?: string;
  user_id?: number | string;
  account_id?: number | string;
  username?: string;
  name?: string;
  tenant_id?: string;
  roles?: string[];
  authorities?: string[];
  jti?: string;
  exp?: number;
}

let oauthConfig: OAuthClientConfig = {
  baseUrl: '',
  clientId: 'eagleWeb',
  redirectUri:
    typeof window !== 'undefined'
      ? `${window.location.origin}/auth/callback`
      : 'http://localhost:3000/auth/callback',
  postLogoutRedirectUri:
    typeof window !== 'undefined'
      ? `${window.location.origin}/login`
      : 'http://localhost:3000/login',
  scope: 'openid profile email phone',
};

export function configureOAuthClient(partial: Partial<OAuthClientConfig>): void {
  oauthConfig = { ...oauthConfig, ...partial };
}

export function getOAuthClientConfig(): OAuthClientConfig {
  return oauthConfig;
}

/** 仅用于前端界面展示（提取 roles / tenant_id / sub），业务鉴权仍完全以服务端校验为准 */
export function decodeJwtClaims(token: string): JwtPayloadClaims {
  try {
    const parts = token.split('.');
    const payload = parts[1];
    if (!payload) {
      return {};
    }
    const normalized = payload.replace(/-/g, '+').replace(/_/g, '/');
    const padded = normalized.padEnd(normalized.length + ((4 - (normalized.length % 4)) % 4), '=');
    const json = new TextDecoder().decode(Uint8Array.from(atob(padded), (ch) => ch.charCodeAt(0)));
    return JSON.parse(json) as JwtPayloadClaims;
  } catch {
    return {};
  }
}

function toTokenSnapshot(res: RawOAuthTokenResponse): TokenSnapshot {
  return {
    accessToken: res.access_token,
    refreshToken: res.refresh_token,
    idToken: res.id_token,
    expiresAt: Date.now() + (res.expires_in || 3600) * 1000,
    scope: res.scope,
  };
}

async function postTokenEndpoint(
  params: Record<string, string>,
  extraHeaders?: Record<string, string>,
): Promise<TokenSnapshot> {
  const body = new URLSearchParams(params);
  const response = await fetch(`${oauthConfig.baseUrl}/oauth2/token`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/x-www-form-urlencoded',
      ...extraHeaders,
    },
    credentials: 'include',
    body: body.toString(),
  });

  if (!response.ok) {
    let detail = `OAuth2 token request failed (${response.status})`;
    try {
      const errJson = (await response.json()) as {
        error_description?: string;
        message?: string;
        error?: string;
      };
      detail = errJson.error_description || errJson.message || errJson.error || detail;
    } catch {
      // keep fallback detail
    }
    throw new Error(detail);
  }

  const data = (await response.json()) as RawOAuthTokenResponse;
  const snapshot = toTokenSnapshot(data);
  tokenStorage.set(snapshot);
  return snapshot;
}

/**
 * 1. 标准 OAuth2 Authorization Code + PKCE 跳转授权（支持密码、微信扫码、短信 Session 登录页）
 */
export async function startPkceAuthorizeRedirect(): Promise<void> {
  const { codeChallenge, state } = await preparePkceTransaction();
  const query = new URLSearchParams({
    response_type: 'code',
    client_id: oauthConfig.clientId,
    redirect_uri: oauthConfig.redirectUri,
    scope: oauthConfig.scope,
    state,
    code_challenge: codeChallenge,
    code_challenge_method: 'S256',
  });
  const authOrigin = (oauthConfig.authorizeBaseUrl ?? oauthConfig.baseUrl).replace(/\/$/, '');
  window.location.assign(`${authOrigin}/oauth2/authorize?${query.toString()}`);
}

/**
 * 2. 授权回调页使用 code + PKCE code_verifier 换取 AccessToken / RefreshToken
 * 内置按 code 维度的并发去重锁，兼容 React 19 StrictMode 开发期双次 useEffect 调用，
 * 避免同一授权码重复消费 PKCE state 或触发两次 /oauth2/token。
 */
const inflightCodeExchanges = new Map<string, Promise<TokenSnapshot>>();

export async function exchangeAuthorizationCode(
  code: string,
  state: string | null,
): Promise<TokenSnapshot> {
  const existing = inflightCodeExchanges.get(code);
  if (existing) {
    return existing;
  }

  const exchangePromise = Promise.resolve()
    .then(() => {
      const { codeVerifier } = consumePkceTransaction(state);
      return postTokenEndpoint({
        grant_type: 'authorization_code',
        client_id: oauthConfig.clientId,
        redirect_uri: oauthConfig.redirectUri,
        code,
        code_verifier: codeVerifier,
      });
    })
    .finally(() => {
      // 短暂保留已完成结果以吸收 StrictMode 紧邻重挂载，随后清理
      setTimeout(() => {
        if (inflightCodeExchanges.get(code) === exchangePromise) {
          inflightCodeExchanges.delete(code);
        }
      }, 5000);
    });

  inflightCodeExchanges.set(code, exchangePromise);
  return exchangePromise;
}

/**
 * 3. 短信验证码直连登录（对齐 eagle-auth-service: grant_type=sms_code）
 */
export async function loginBySmsCode(phone: string, code: string): Promise<TokenSnapshot> {
  return postTokenEndpoint({
    grant_type: 'sms_code',
    client_id: oauthConfig.clientId,
    phone,
    code,
    scope: oauthConfig.scope,
  });
}

/**
 * 4. 并发锁无感刷新令牌（多个请求同时 401 时复用同一刷新 Promise，避免重复换票触发吊销）
 */
let refreshingPromise: Promise<TokenSnapshot | null> | null = null;

export async function refreshAccessToken(): Promise<TokenSnapshot | null> {
  if (refreshingPromise) {
    return refreshingPromise;
  }

  const current = tokenStorage.get();
  if (!current?.refreshToken) {
    return null;
  }

  refreshingPromise = postTokenEndpoint({
    grant_type: 'refresh_token',
    client_id: oauthConfig.clientId,
    refresh_token: current.refreshToken,
  })
    .then((snapshot) => {
      broadcastAuthSync('auth:token-refreshed', { snapshot });
      return snapshot;
    })
    .catch(() => {
      tokenStorage.clear();
      return null;
    })
    .finally(() => {
      refreshingPromise = null;
    });

  return refreshingPromise;
}

/**
 * 获取当前有效 Access Token：若已过期且存在 refreshToken，则先并发去重续期再返回最新令牌。
 * 供 STOMP WebSocket 重连与 AI 流式请求共用。
 */
export async function getValidAccessToken(): Promise<string | null> {
  const current = tokenStorage.get();
  if (!current?.accessToken) {
    return null;
  }
  if (current.accessToken.startsWith('mock.') || !tokenStorage.isExpired()) {
    return current.accessToken;
  }
  const refreshed = await refreshAccessToken();
  return refreshed?.accessToken ?? null;
}

/**
 * 5. 多租户切换授权（严格对齐 eagle-auth-service: TenantSwitchAuthenticationConverter）
 * 通过 grant_type=tenant_switch + subject_token/Bearer + tenant_id 换取绑定新租户与裁剪角色的新 JWT。
 */
export async function switchTenantToken(targetTenantId: string): Promise<TokenSnapshot> {
  const current = tokenStorage.get();
  if (!current?.accessToken) {
    throw new Error('切换租户必须提供当前有效访问令牌');
  }
  return postTokenEndpoint(
    {
      grant_type: 'tenant_switch',
      client_id: oauthConfig.clientId,
      tenant_id: targetTenantId,
      subject_token: current.accessToken,
      scope: oauthConfig.scope,
    },
    {
      Authorization: `Bearer ${current.accessToken}`,
    },
  );
}

/**
 * 构造后端退出登录 URL：
 * - 持有 id_token 时遵循标准 OIDC RP-Initiated Logout（`/connect/logout?id_token_hint=...&post_logout_redirect_uri=...`），
 *   与 eagle-auth-service 的 post-logout-redirect-uris 白名单严格对齐；
 * - 无 id_token 时回退至 `/logout` 清理授权中心 Session。
 */
export function buildOidcLogoutUrl(idTokenHint?: string): string {
  const authOrigin = (oauthConfig.authorizeBaseUrl ?? oauthConfig.baseUrl).replace(/\/$/, '');
  if (idTokenHint) {
    const query = new URLSearchParams({
      id_token_hint: idTokenHint,
      post_logout_redirect_uri: oauthConfig.postLogoutRedirectUri,
    });
    return `${authOrigin}/connect/logout?${query.toString()}`;
  }
  return `${authOrigin}/logout`;
}

const PENDING_REVOKE_KEY = 'eagle.auth.pending_revoke_token';

async function postRevokeToken(
  token: string,
  tokenTypeHint?: 'access_token' | 'refresh_token',
): Promise<void> {
  const params: Record<string, string> = {
    token,
    client_id: oauthConfig.clientId,
  };
  if (tokenTypeHint) {
    params.token_type_hint = tokenTypeHint;
  }
  await fetch(`${oauthConfig.baseUrl}/oauth2/revoke`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/x-www-form-urlencoded',
    },
    credentials: 'include',
    body: new URLSearchParams(params).toString(),
  }).catch(() => {
    // 撤销接口不可达时不阻塞前端本地清理
  });
}

/**
 * 在 OIDC `/connect/logout` 回跳至前端 `/login` 后补做一次 `refresh_token` 吊销：
 * Spring Authorization Server 撤销 `refresh_token` 会级联作废同授权下的 `id_token`，
 * 若在跳转 `/connect/logout` 前先吊销 `refresh_token`，会导致 `id_token_hint` 校验报 400 invalid_token。
 */
export async function flushPendingTokenRevocation(): Promise<void> {
  if (typeof sessionStorage === 'undefined') {
    return;
  }
  let pending: string | null = null;
  try {
    pending = sessionStorage.getItem(PENDING_REVOKE_KEY);
    if (pending) {
      sessionStorage.removeItem(PENDING_REVOKE_KEY);
    }
  } catch {
    return;
  }
  if (pending && !pending.startsWith('mock.')) {
    await postRevokeToken(pending, 'refresh_token');
  }
}

/**
 * 6. 撤销令牌并清理本地凭证，可选跳转到授权服务器 `/connect/logout` 彻底清理 SSO Session。
 * - 若走 OIDC `/connect/logout`（且持有 `id_token`）：由于 `eagle-auth-service` 的 `RevocableAuthorizationService`
 *   在撤销 access_token 或 refresh_token 时会立即删除整行 `oauth2_authorization` 记录，若先调 `/oauth2/revoke`
 *   会导致 `/connect/logout` 校验 `id_token_hint` 返回 400 invalid_token。
 *   因此须先将待吊销令牌写入一次性 `sessionStorage`，跳转 `/connect/logout` 清理 SSO Session 回跳 `/login` 后，
 *   再由 `flushPendingTokenRevocation()` 统一完成远程 `/oauth2/revoke`（同步写审计与清理在线态）。
 * - 否则直接吊销 `refresh_token ?? access_token`。
 */
export async function performOAuthLogout(
  redirectToAuthLogout = false,
  revokeRemote = false,
): Promise<void> {
  const current = tokenStorage.get();
  const idTokenHint = current?.idToken;
  const willUseOidcLogout =
    redirectToAuthLogout && Boolean(idTokenHint) && typeof window !== 'undefined';

  if (revokeRemote && current?.accessToken && !current.accessToken.startsWith('mock.')) {
    const tokenToRevoke = current.refreshToken ?? current.accessToken;
    if (willUseOidcLogout && typeof sessionStorage !== 'undefined') {
      try {
        sessionStorage.setItem(PENDING_REVOKE_KEY, tokenToRevoke);
      } catch {
        // 隐私模式受限时回退立即吊销
        await postRevokeToken(tokenToRevoke);
      }
    } else {
      await postRevokeToken(tokenToRevoke, current.refreshToken ? 'refresh_token' : 'access_token');
    }
  }

  tokenStorage.clear();
  if (redirectToAuthLogout && typeof window !== 'undefined') {
    window.location.assign(buildOidcLogoutUrl(idTokenHint));
  }
}
