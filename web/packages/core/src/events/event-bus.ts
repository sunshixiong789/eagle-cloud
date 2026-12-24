/**
 * 跨模块强类型事件总线：
 * 架构红线规定 modules/* 之间严禁直接互相 import，跨模块松耦合通知统一通过 EventBus 或路由跳转完成。
 */

export interface EagleEventMap {
  'tenant:switched': { tenantId: string };
  'auth:logged-out': { reason?: string };
  'message:received': { title: string; content: string; destination: string };
  'module:tab-refresh': { path: string };
  'module:custom': { source: string; type: string; payload?: unknown };
}

type EventHandler<T> = (payload: T) => void;

export class EagleEventBus {
  private readonly listeners = new Map<keyof EagleEventMap, Set<EventHandler<unknown>>>();

  on<K extends keyof EagleEventMap>(event: K, handler: EventHandler<EagleEventMap[K]>): () => void {
    const existing = this.listeners.get(event) ?? new Set<EventHandler<unknown>>();
    existing.add(handler as EventHandler<unknown>);
    this.listeners.set(event, existing);

    return () => {
      existing.delete(handler as EventHandler<unknown>);
    };
  }

  emit<K extends keyof EagleEventMap>(event: K, payload: EagleEventMap[K]): void {
    const handlers = this.listeners.get(event);
    if (!handlers) {
      return;
    }
    for (const handler of handlers) {
      handler(payload);
    }
  }

  clear(): void {
    this.listeners.clear();
  }
}

export const eagleEventBus = new EagleEventBus();
