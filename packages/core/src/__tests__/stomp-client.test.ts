import { type IFrame, Client as StompClient } from '@stomp/stompjs';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { computeStompReconnectDelay, EagleStompClient } from '../realtime/stomp-client';

afterEach(() => {
  vi.restoreAllMocks();
});

describe('P0-5: EagleStompClient dynamic Authorization renewal & backoff hardening', () => {
  it('refreshes Authorization connectHeaders in beforeConnect before each reconnect attempt', async () => {
    let capturedClient: StompClient | null = null;
    vi.spyOn(StompClient.prototype, 'activate').mockImplementation(function (this: StompClient) {
      capturedClient = this;
    });

    let currentToken = 'jwt-stomp-v1';
    const stomp = new EagleStompClient({
      endpoint: 'ws://localhost:8080/system/ws-stomp',
      getAccessToken: async () => currentToken,
      tenantId: 'eagle-hq',
    });

    stomp.connect();
    expect(capturedClient).not.toBeNull();

    const client = capturedClient as unknown as StompClient;
    await client.beforeConnect(client);
    expect(client.connectHeaders.Authorization).toBe('Bearer jwt-stomp-v1');

    // Token rotates before STOMP reconnects
    currentToken = 'jwt-stomp-v2';
    await client.beforeConnect(client);
    expect(client.connectHeaders.Authorization).toBe('Bearer jwt-stomp-v2');
  });

  it('computes exponential backoff with jitter capped at maxReconnectDelayMs', () => {
    expect(computeStompReconnectDelay(1, 1000, 30000, () => 0)).toBe(1000);
    expect(computeStompReconnectDelay(2, 1000, 30000, () => 0)).toBe(2000);
    expect(computeStompReconnectDelay(3, 1000, 30000, () => 0.5)).toBe(4500);
    expect(computeStompReconnectDelay(10, 1000, 30000, () => 1)).toBe(30000);
  });

  it('escalates reconnectDelay on close and stops reconnecting after consecutive auth failures', () => {
    let capturedClient: StompClient | null = null;
    vi.spyOn(StompClient.prototype, 'activate').mockImplementation(function (this: StompClient) {
      capturedClient = this;
    });
    const deactivateSpy = vi
      .spyOn(StompClient.prototype, 'deactivate')
      .mockImplementation(async () => {});

    const stomp = new EagleStompClient({
      endpoint: 'ws://localhost:8080/system/ws-stomp',
      getAccessToken: async () => 'jwt-valid',
      baseReconnectDelayMs: 1000,
      maxReconnectDelayMs: 8000,
      maxAuthFailures: 2,
    });

    stomp.connect();
    const client = capturedClient as unknown as StompClient;

    client.onWebSocketClose(new Event('close') as unknown as CloseEvent);
    const delayAfterFirstClose = client.reconnectDelay;
    client.onWebSocketClose(new Event('close') as unknown as CloseEvent);
    expect(client.reconnectDelay).toBeGreaterThanOrEqual(delayAfterFirstClose);

    const authErrorFrame: IFrame = {
      command: 'ERROR',
      headers: { message: '401 Unauthorized JWT expired' },
      body: '',
      isBinaryBody: false,
      binaryBody: new Uint8Array(),
    };
    client.onStompError(authErrorFrame);
    expect(deactivateSpy).not.toHaveBeenCalled();

    client.onStompError(authErrorFrame);
    expect(client.reconnectDelay).toBe(0);
    expect(deactivateSpy).toHaveBeenCalledTimes(1);
  });
});
