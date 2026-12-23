/**
 * 跨标签页认证与租户状态同步通道（BroadcastChannel）：
 * 解决纯 SPA 场景下多个标签页之间「登出 / 切租户 / Token 刷新」状态撕裂问题。
 */

export type AuthSyncMessage =
  | { type: 'auth:login'; senderId: string }
  | { type: 'auth:tenant-switched'; senderId: string; tenantId: string }
  | { type: 'auth:logout'; senderId: string }
  | { type: 'auth:token-refreshed'; senderId: string };

const CHANNEL_NAME = 'eagle.auth.sync';

const tabSenderId =
  typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
    ? crypto.randomUUID()
    : `tab-${Date.now()}-${Math.random().toString(16).slice(2)}`;

let channel: BroadcastChannel | null = null;

function ensureChannel(): BroadcastChannel | null {
  if (typeof BroadcastChannel === 'undefined') {
    return null;
  }
  if (!channel) {
    channel = new BroadcastChannel(CHANNEL_NAME);
  }
  return channel;
}

export function broadcastAuthSync(
  type: AuthSyncMessage['type'],
  extra?: { tenantId?: string },
): void {
  const ch = ensureChannel();
  if (!ch) {
    return;
  }
  const message: AuthSyncMessage =
    type === 'auth:tenant-switched'
      ? { type, senderId: tabSenderId, tenantId: extra?.tenantId ?? '' }
      : { type, senderId: tabSenderId };
  try {
    ch.postMessage(message);
  } catch {
    // 忽略通道已关闭等异常
  }
}

export function subscribeAuthSync(listener: (message: AuthSyncMessage) => void): () => void {
  const ch = ensureChannel();
  if (!ch) {
    return () => {};
  }
  const onMessage = (event: MessageEvent<AuthSyncMessage>) => {
    const data = event.data;
    if (!data || data.senderId === tabSenderId) {
      return;
    }
    listener(data);
  };
  ch.addEventListener('message', onMessage);
  return () => {
    ch.removeEventListener('message', onMessage);
  };
}
