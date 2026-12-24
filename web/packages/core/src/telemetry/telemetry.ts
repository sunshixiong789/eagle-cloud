export type TelemetryEventKind =
  'error' | 'web-vital' | 'api-deprecation' | 'remote-mf-failure' | 'custom';

export interface TelemetryEvent {
  kind: TelemetryEventKind;
  name: string;
  timestamp: string;
  release?: string;
  tenantId?: string | null;
  routePath?: string;
  traceId?: string;
  url?: string;
  payload?: Record<string, unknown>;
}

export interface TelemetryRuntimeContext {
  tenantId?: string | null;
  routePath?: string;
}

export interface TelemetryConfigureOptions {
  release?: string;
  getContext?: () => TelemetryRuntimeContext;
}

const SENSITIVE_QUERY_KEYS = new Set([
  'token',
  'access_token',
  'refresh_token',
  'id_token',
  'code',
  'password',
  'secret',
  'phone',
  'authorization',
]);

const JWT_OR_BEARER_REGEX =
  /(?:Bearer\s+)?eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}/g;
const PHONE_REGEX = /(?<!\d)1[3-9]\d{9}(?!\d)/g;

export function scrubSensitiveString(input: string): string {
  return input
    .replace(JWT_OR_BEARER_REGEX, '[REDACTED_TOKEN]')
    .replace(PHONE_REGEX, '[REDACTED_PHONE]');
}

export function scrubUrl(rawUrl: string): string {
  try {
    const parsed = new URL(rawUrl, 'http://localhost');
    for (const key of [...parsed.searchParams.keys()]) {
      if (SENSITIVE_QUERY_KEYS.has(key.toLowerCase())) {
        parsed.searchParams.set(key, '[REDACTED]');
      }
    }
    const serialized =
      rawUrl.startsWith('http://') || rawUrl.startsWith('https://')
        ? parsed.toString()
        : `${parsed.pathname}${parsed.search}${parsed.hash}`;
    return scrubSensitiveString(serialized);
  } catch {
    return scrubSensitiveString(rawUrl);
  }
}

export function scrubTelemetryValue(value: unknown, depth = 0): unknown {
  if (depth > 4) {
    return '[TRUNCATED]';
  }
  if (typeof value === 'string') {
    return scrubSensitiveString(value);
  }
  if (Array.isArray(value)) {
    return value.map((item) => scrubTelemetryValue(item, depth + 1));
  }
  if (value && typeof value === 'object') {
    const out: Record<string, unknown> = {};
    for (const [key, val] of Object.entries(value as Record<string, unknown>)) {
      if (SENSITIVE_QUERY_KEYS.has(key.toLowerCase())) {
        out[key] = '[REDACTED]';
      } else {
        out[key] = scrubTelemetryValue(val, depth + 1);
      }
    }
    return out;
  }
  return value;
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
  private release?: string;
  private contextProvider?: () => TelemetryRuntimeContext;

  configure(options: TelemetryConfigureOptions): void {
    if (options.release !== undefined) {
      this.release = options.release;
    }
    if (options.getContext !== undefined) {
      this.contextProvider = options.getContext;
    }
  }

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
    const ctx = this.contextProvider?.();
    const rawUrl = event.url ?? (typeof window !== 'undefined' ? window.location.href : undefined);
    const fullEvent: TelemetryEvent = {
      ...event,
      release: event.release ?? this.release,
      tenantId: event.tenantId !== undefined ? event.tenantId : ctx?.tenantId,
      routePath:
        event.routePath ??
        ctx?.routePath ??
        (typeof window !== 'undefined' ? window.location.pathname : undefined),
      timestamp: event.timestamp ?? new Date().toISOString(),
      url: rawUrl ? scrubUrl(rawUrl) : undefined,
      payload: event.payload
        ? (scrubTelemetryValue(event.payload) as Record<string, unknown>)
        : undefined,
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

    observe('paint', (entries) => {
      for (const entry of entries) {
        if (entry.name === 'first-contentful-paint') {
          this.reportWebVital({ name: 'FCP', value: Math.round(entry.startTime) });
        }
      }
    });

    observe('navigation', (entries) => {
      const nav = entries[0] as (PerformanceEntry & { responseStart?: number }) | undefined;
      if (nav && typeof nav.responseStart === 'number' && nav.responseStart > 0) {
        this.reportWebVital({ name: 'TTFB', value: Math.round(nav.responseStart) });
      }
    });

    let maxInp = 0;
    observe('event', (entries) => {
      for (const entry of entries) {
        const evtEntry = entry as PerformanceEntry & { interactionId?: number };
        if (
          typeof evtEntry.interactionId === 'number' &&
          evtEntry.interactionId > 0 &&
          entry.duration > maxInp
        ) {
          maxInp = Math.round(entry.duration);
          this.reportWebVital({ name: 'INP', value: maxInp });
        }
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
