import { Client, type IMessage, type StompSubscription } from '@stomp/stompjs';

export type RealtimeStatus = 'disconnected' | 'connecting' | 'connected' | 'error';

export interface RealtimeMessageEvent {
  destination: string;
  body: string;
  receivedAt: string;
}

export interface EagleStompOptions {
  /** 网关 WebSocket 地址，默认同源 ws(s)://<host>/system/ws-stomp */
  endpoint?: string;
  /** 动态获取当前有效 Access Token（CONNECT 帧携带 Authorization: Bearer <JWT>） */
  getAccessToken: () => string | null;
  /** 当前绑定的租户 ID（用于多租户隔离公告主题 /topic/tenants/{tenantId}/announcements） */
  tenantId?: string | null;
  onStatusChange?: (status: RealtimeStatus) => void;
  onMessage?: (event: RealtimeMessageEvent) => void;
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
 */
export class EagleStompClient {
  private client: Client | null = null;
  private subscriptions: StompSubscription[] = [];
  private readonly options: EagleStompOptions;

  constructor(options: EagleStompOptions) {
    this.options = options;
  }

  connect(): void {
    const token = this.options.getAccessToken();
    if (!token || token.startsWith('mock.')) {
      this.options.onStatusChange?.('disconnected');
      return;
    }

    this.disconnect();
    this.options.onStatusChange?.('connecting');

    const client = new Client({
      brokerURL: resolveWsUrl(this.options.endpoint),
      connectHeaders: {
        Authorization: `Bearer ${token}`,
      },
      reconnectDelay: 5000,
      heartbeatIncoming: 15000,
      heartbeatOutgoing: 15000,
      onConnect: () => {
        this.options.onStatusChange?.('connected');
        this.setupSubscriptions(client);
      },
      onDisconnect: () => {
        this.options.onStatusChange?.('disconnected');
      },
      onStompError: () => {
        this.options.onStatusChange?.('error');
      },
      onWebSocketClose: () => {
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
    if (this.client) {
      void this.client.deactivate();
      this.client = null;
    }
  }
}
