/**
 * OAuth2 PKCE (RFC 7636) 与防 CSRF state 工具。
 * 对齐 eagle-auth-service 公开客户端 eagleWeb（强制要求 S256 PKCE）。
 */

const PKCE_VERIFIER_KEY = 'eagle.oauth.pkce_verifier';
const PKCE_STATE_KEY = 'eagle.oauth.state';

function base64UrlEncode(bytes: Uint8Array): string {
  let binary = '';
  for (const b of bytes) {
    binary += String.fromCharCode(b);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function generateRandomString(byteLength = 32): string {
  const bytes = new Uint8Array(byteLength);
  globalThis.crypto.getRandomValues(bytes);
  return base64UrlEncode(bytes);
}

export async function createPkceChallenge(verifier: string): Promise<string> {
  const data = new TextEncoder().encode(verifier);
  const digest = await globalThis.crypto.subtle.digest('SHA-256', data);
  return base64UrlEncode(new Uint8Array(digest));
}

export async function preparePkceTransaction(): Promise<{
  codeVerifier: string;
  codeChallenge: string;
  state: string;
}> {
  const codeVerifier = generateRandomString(48);
  const codeChallenge = await createPkceChallenge(codeVerifier);
  const state = generateRandomString(24);

  if (typeof sessionStorage !== 'undefined') {
    sessionStorage.setItem(PKCE_VERIFIER_KEY, codeVerifier);
    sessionStorage.setItem(PKCE_STATE_KEY, state);
  }

  return { codeVerifier, codeChallenge, state };
}

export function consumePkceTransaction(expectedState: string | null): {
  codeVerifier: string;
} {
  if (typeof sessionStorage === 'undefined') {
    throw new Error('PKCE session storage is unavailable');
  }
  const savedState = sessionStorage.getItem(PKCE_STATE_KEY);
  const codeVerifier = sessionStorage.getItem(PKCE_VERIFIER_KEY);
  sessionStorage.removeItem(PKCE_STATE_KEY);
  sessionStorage.removeItem(PKCE_VERIFIER_KEY);

  if (!savedState || !expectedState || savedState !== expectedState) {
    throw new Error('OAuth2 state mismatch or expired');
  }
  if (!codeVerifier) {
    throw new Error('Missing PKCE code_verifier');
  }
  return { codeVerifier };
}
