export type TelemetryEventKind =
  'error' | 'web-vital' | 'api-deprecation' | 'remote-mf-failure' | 'custom';

export interface TelemetryEvent {
  kind: TelemetryEventKind;
  name: string;
  timestamp: string;
  traceId?: string;
  url?: string;
  payload?: Record<string, unknown>;
}

export interface TelemetryReporter {
  report: (event: TelemetryEvent) => void;
  flush?: () => void;
}

interface FetchLaterInit extends RequestInit {
  activateAfter?: number;
}

type FetchLaterFn = (url: string, init?: FetchLaterInit) => { readonly activated: boolean };

function dispatchBeacon(endpoint: string, body: string): void {
  if (typeof globalThis === 'undefined') {
    return;
  }

  const maybeFetchLater = (globalThis as unknown as { fetchLater?: FetchLaterFn }).fetchLater;
  if (typeof maybeFetchLater === 'function') {
    try {
      maybeFetchLater(endpoint, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body,
        activateAfter: 10_000,
      });
      return;
    } catch {
      // 配额超限时回退 keepalive fetch / sendBeacon
    }
  }

  if (typeof fetch === 'function') {
    void fetch(endpoint, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body,
      keepalive: true,
    }).catch(() => {
      // 观测上报失败绝不干扰主业务
    });
    return;
  }

  if (typeof navigator !== 'undefined' && typeof navigator.sendBeacon === 'function') {
    navigator.sendBeacon(endpoint, body);
  }
}

/**
 * 基于现代 `fetchLater()`（带 keepalive/sendBeacon 优雅降级）的批量观测上报器，
 * 避免阻塞页面卸载与 bfcache。
 */
export function createBeaconTelemetryReporter(
  endpoint: string,
  maxBatchSize = 20,
): TelemetryReporter {
  let queue: TelemetryEvent[] = [];

  const flush = () => {
    if (!endpoint || queue.length === 0) {
      return;
    }
    const batch = queue;
    queue = [];
    dispatchBeacon(endpoint, JSON.stringify({ events: batch }));
  };

  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'hidden') {
        flush();
      }
    });
  }

  return {
    report(event) {
      queue.push(event);
      if (queue.length >= maxBatchSize || event.kind === 'error') {
        flush();
      }
    },
    flush,
  };
}

export function createConsoleTelemetryReporter(): TelemetryReporter {
  return {
    report(event) {
      if (event.kind === 'error' || event.kind === 'remote-mf-failure') {
        console.error('[EagleTelemetry]', event.name, event);
      } else if (event.kind === 'api-deprecation') {
        console.warn('[EagleTelemetry]', event.name, event);
      }
    },
  };
}

class EagleTelemetryClient {
  private reporters: TelemetryReporter[] = [createConsoleTelemetryReporter()];
  private globalHandlersInstalled = false;

  setReporters(reporters: TelemetryReporter[]): void {
    this.reporters = reporters;
  }

  addReporter(reporter: TelemetryReporter): () => void {
    this.reporters.push(reporter);
    return () => {
      this.reporters = this.reporters.filter((r) => r !== reporter);
    };
  }

  report(
    event: Omit<TelemetryEvent, 'timestamp' | 'url'> &
      Partial<Pick<TelemetryEvent, 'timestamp' | 'url'>>,
  ): void {
    const fullEvent: TelemetryEvent = {
      ...event,
      timestamp: event.timestamp ?? new Date().toISOString(),
      url: event.url ?? (typeof window !== 'undefined' ? window.location.href : undefined),
    };
    for (const reporter of this.reporters) {
      try {
        reporter.report(fullEvent);
      } catch {
        // 观测上报器异常隔离
      }
    }
  }

  reportError(error: unknown, context?: Record<string, unknown>, traceId?: string): void {
    const err = error instanceof Error ? error : new Error(String(error));
    this.report({
      kind: 'error',
      name: err.name || 'Error',
      traceId,
      payload: {
        message: err.message,
        stack: err.stack,
        ...context,
      },
    });
  }

  reportApiDeprecation(info: { path: string; deprecation?: string; sunset?: string }): void {
    this.report({
      kind: 'api-deprecation',
      name: 'api.deprecated',
      payload: info,
    });
  }

  reportRemoteFailure(info: { mfName: string; entry: string; reason: string }): void {
    this.report({
      kind: 'remote-mf-failure',
      name: 'mf.remote.load_failed',
      payload: info,
    });
  }

  reportWebVital(metric: { name: 'LCP' | 'CLS' | 'INP' | 'FCP' | 'TTFB'; value: number }): void {
    this.report({
      kind: 'web-vital',
      name: `cwv.${metric.name.toLowerCase()}`,
      payload: metric,
    });
  }

  /**
   * 挂载浏览器全局未捕获异常、Unhandled Rejection 与原生 Core Web Vitals 观察器
   */
  installBrowserObservers(): void {
    if (this.globalHandlersInstalled || typeof window === 'undefined') {
      return;
    }
    this.globalHandlersInstalled = true;

    window.addEventListener('error', (event) => {
      this.reportError(event.error ?? event.message, {
        source: 'window.error',
        filename: event.filename,
        lineno: event.lineno,
      });
    });

    window.addEventListener('unhandledrejection', (event) => {
      this.reportError(event.reason, {
        source: 'window.unhandledrejection',
      });
    });

    if (typeof PerformanceObserver === 'undefined') {
      return;
    }

    const observe = (type: string, handler: (entries: PerformanceEntryList) => void) => {
      try {
        const observer = new PerformanceObserver((list) => handler(list.getEntries()));
        observer.observe({ type, buffered: true } as PerformanceObserverInit);
      } catch {
        // 浏览器不支持该 entryType 时静默跳过
      }
    };

    observe('largest-contentful-paint', (entries) => {
      const last = entries[entries.length - 1];
      if (last) {
        this.reportWebVital({ name: 'LCP', value: Math.round(last.startTime) });
      }
    });

    let clsValue = 0;
    observe('layout-shift', (entries) => {
      for (const entry of entries) {
        const shift = entry as PerformanceEntry & { value?: number; hadRecentInput?: boolean };
        if (!shift.hadRecentInput && typeof shift.value === 'number') {
          clsValue += shift.value;
        }
      }
      if (clsValue > 0) {
        this.reportWebVital({ name: 'CLS', value: Number(clsValue.toFixed(4)) });
      }
    });
  }

  flush(): void {
    for (const reporter of this.reporters) {
      reporter.flush?.();
    }
  }
}

export const eagleTelemetry = new EagleTelemetryClient();
