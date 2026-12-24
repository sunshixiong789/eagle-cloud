import { Client, type IFrame, type IMessage, type StompSubscription } from '@stomp/stompjs';

export type RealtimeStatus = 'disconnected' | 'connecting' | 'connected' | 'error';

export interface RealtimeMessageEvent {
  destination: string;
  body: string;
  receivedAt: string;
}

export interface EagleStompOptions {
  /** 网关 WebSocket 地址，默认同源 ws(s)://<host>/system/ws-stomp */
  endpoint?: string;
  /** 动态获取当前有效 Access Token（每次建连与断线重连都会通过 beforeConnect 重新获取最新 JWT） */
  getAccessToken: () => string | null | Promise<string | null>;
  /** 当前绑定的租户 ID（用于多租户隔离公告主题 /topic/tenants/{tenantId}/announcements） */
  tenantId?: string | null;
  /** 初始重连延迟（毫秒），默认 1000ms，按指数退避 + 抖动增长 */
  baseReconnectDelayMs?: number;
  /** 最大重连延迟（毫秒），默认 30000ms */
  maxReconnectDelayMs?: number;
  /** 连续认证/授权失败熔断阈值，默认 3 次后停止自动重连 */
  maxAuthFailures?: number;
  onStatusChange?: (status: RealtimeStatus) => void;
  onMessage?: (event: RealtimeMessageEvent) => void;
}

const DEFAULT_BASE_RECONNECT_DELAY_MS = 1_000;
const DEFAULT_MAX_RECONNECT_DELAY_MS = 30_000;
const DEFAULT_MAX_AUTH_FAILURES = 3;

export function computeStompReconnectDelay(
  attempt: number,
  baseMs = DEFAULT_BASE_RECONNECT_DELAY_MS,
  maxMs = DEFAULT_MAX_RECONNECT_DELAY_MS,
  randomFn: () => number = Math.random,
): number {
  const safeAttempt = Math.max(1, Math.floor(attempt));
  const exp = Math.min(maxMs, baseMs * 2 ** (safeAttempt - 1));
  const jitter = Math.floor(exp * 0.25 * Math.min(1, Math.max(0, randomFn())));
  return Math.min(maxMs, exp + jitter);
}

function isAuthStompFrame(frame: IFrame): boolean {
  const raw = `${frame.headers?.message ?? ''} ${frame.body ?? ''}`.toLowerCase();
  return (
    raw.includes('401') ||
    raw.includes('403') ||
    raw.includes('unauthorized') ||
    raw.includes('access denied') ||
    raw.includes('accessdenied') ||
    raw.includes('jwt') ||
    raw.includes('token')
  );
}

function resolveWsUrl(endpoint = '/system/ws-stomp'): string {
  if (endpoint.startsWith('ws://') || endpoint.startsWith('wss://')) {
    return endpoint;
  }
  if (typeof window === 'undefined') {
    return `ws://localhost:8080${endpoint}`;
  }
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${protocol}//${window.location.host}${endpoint}`;
}

/**
 * Eagle System STOMP WebSocket 客户端：
 * 对齐 eagle-services/docs/websocket.md：
 * - 对外端点：/system/ws-stomp
 * - CONNECT 帧发送 Authorization: Bearer <JWT>
 * - 私信订阅：/user/queue/messages
 * - 公告订阅：多租户模式下强制订阅 /topic/tenants/{tenantId}/announcements
 * - 内置指数退避 + 抖动重连与连续鉴权失败熔断，避免网关重启或会话失效时引发重连风暴
 */
export class EagleStompClient {
  private client: Client | null = null;
  private subscriptions: StompSubscription[] = [];
  private reconnectAttempts = 0;
  private consecutiveAuthFailures = 0;
  private readonly options: EagleStompOptions;

  constructor(options: EagleStompOptions) {
    this.options = options;
  }

  connect(): void {
    this.disconnect();
    this.reconnectAttempts = 0;
    this.consecutiveAuthFailures = 0;
    this.options.onStatusChange?.('connecting');

    const baseDelay = this.options.baseReconnectDelayMs ?? DEFAULT_BASE_RECONNECT_DELAY_MS;
    const maxDelay = this.options.maxReconnectDelayMs ?? DEFAULT_MAX_RECONNECT_DELAY_MS;
    const maxAuthFailures = this.options.maxAuthFailures ?? DEFAULT_MAX_AUTH_FAILURES;

    const client = new Client({
      brokerURL: resolveWsUrl(this.options.endpoint),
      reconnectDelay: baseDelay,
      heartbeatIncoming: 15000,
      heartbeatOutgoing: 15000,
      beforeConnect: async (activeClient) => {
        const freshToken = await this.options.getAccessToken();
        if (!freshToken || freshToken.startsWith('mock.')) {
          activeClient.connectHeaders = {};
          this.options.onStatusChange?.('disconnected');
          void activeClient.deactivate();
          return;
        }
        activeClient.connectHeaders = {
          Authorization: `Bearer ${freshToken}`,
        };
      },
      onConnect: () => {
        this.reconnectAttempts = 0;
        this.consecutiveAuthFailures = 0;
        client.reconnectDelay = baseDelay;
        this.options.onStatusChange?.('connected');
        this.setupSubscriptions(client);
      },
      onDisconnect: () => {
        this.options.onStatusChange?.('disconnected');
      },
      onStompError: (frame) => {
        this.options.onStatusChange?.('error');
        if (isAuthStompFrame(frame)) {
          this.consecutiveAuthFailures += 1;
          if (this.consecutiveAuthFailures >= maxAuthFailures) {
            client.reconnectDelay = 0;
            void client.deactivate();
            return;
          }
        }
        this.reconnectAttempts += 1;
        client.reconnectDelay = computeStompReconnectDelay(
          this.reconnectAttempts,
          baseDelay,
          maxDelay,
        );
      },
      onWebSocketClose: () => {
        this.reconnectAttempts += 1;
        client.reconnectDelay = computeStompReconnectDelay(
          this.reconnectAttempts,
          baseDelay,
          maxDelay,
        );
        this.options.onStatusChange?.('disconnected');
      },
    });

    this.client = client;
    client.activate();
  }

  private setupSubscriptions(client: Client): void {
    const handleFrame = (destination: string) => (msg: IMessage) => {
      this.options.onMessage?.({
        destination,
        body: msg.body,
        receivedAt: new Date().toISOString(),
      });
    };

    const privateDest = '/user/queue/messages';
    this.subscriptions.push(client.subscribe(privateDest, handleFrame(privateDest)));

    const announcementDest = this.options.tenantId
      ? `/topic/tenants/${this.options.tenantId}/announcements`
      : '/topic/announcements';
    this.subscriptions.push(client.subscribe(announcementDest, handleFrame(announcementDest)));
  }

  disconnect(): void {
    for (const sub of this.subscriptions) {
      try {
        sub.unsubscribe();
      } catch {
        // ignore unsubscribe on closed socket
      }
    }
    this.subscriptions = [];
    this.reconnectAttempts = 0;
    this.consecutiveAuthFailures = 0;
    if (this.client) {
      void this.client.deactivate();
      this.client = null;
    }
  }
}
