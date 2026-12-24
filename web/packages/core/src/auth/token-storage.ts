/**
 * Token 存储层：内存优先 + sessionStorage 持久化（同标签页刷新不掉线，关闭标签页自动销毁）。
 * 注意：绝不在 URL 中传递 Token（遵循 eagle-cloud 安全规则 05-security.md）。
 */

export interface TokenSnapshot {
  accessToken: string;
  refreshToken?: string;
  idToken?: string;
  expiresAt: number;
  scope?: string;
}

const STORAGE_KEY = 'eagle.auth.token_snapshot';

let memorySnapshot: TokenSnapshot | null = null;

function readSession(): TokenSnapshot | null {
  if (typeof sessionStorage === 'undefined') {
    return null;
  }
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    if (!raw) {
      return null;
    }
    return JSON.parse(raw) as TokenSnapshot;
  } catch {
    return null;
  }
}

export const tokenStorage = {
  get(): TokenSnapshot | null {
    if (memorySnapshot) {
      return memorySnapshot;
    }
    memorySnapshot = readSession();
    return memorySnapshot;
  },

  set(snapshot: TokenSnapshot): void {
    memorySnapshot = snapshot;
    if (typeof sessionStorage !== 'undefined') {
      try {
        sessionStorage.setItem(STORAGE_KEY, JSON.stringify(snapshot));
      } catch {
        // 隐私模式下 sessionStorage 可能受限，保留内存态继续工作
      }
    }
  },

  clear(): void {
    memorySnapshot = null;
    if (typeof sessionStorage !== 'undefined') {
      try {
        sessionStorage.removeItem(STORAGE_KEY);
      } catch {
        // ignore
      }
    }
  },

  isExpired(bufferSeconds = 30): boolean {
    const snap = this.get();
    if (!snap) {
      return true;
    }
    return Date.now() >= snap.expiresAt - bufferSeconds * 1000;
  },
};
