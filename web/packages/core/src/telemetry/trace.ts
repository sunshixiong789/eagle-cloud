/**
 * W3C Trace Context 生成与解析工具：
 * 为每笔前端 HTTP 请求生成标准 `traceparent: 00-<traceId>-<spanId>-01`，
 * 与后端 eagle-tracing-starter (OTLP) 串联端到端全链路追踪。
 */

function randomHex(byteLength: number): string {
  const bytes = new Uint8Array(byteLength);
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < byteLength; i += 1) {
      bytes[i] = Math.floor(Math.random() * 256);
    }
  }
  let hex = '';
  for (const byte of bytes) {
    hex += byte.toString(16).padStart(2, '0');
  }
  // W3C Trace Context 规定 traceId / spanId 不得全为 0
  if (/^0+$/.test(hex)) {
    return `${hex.slice(0, -1)}1`;
  }
  return hex;
}

export function generateTraceId(): string {
  return randomHex(16);
}

export function generateSpanId(): string {
  return randomHex(8);
}

export interface TraceContextPair {
  traceId: string;
  spanId: string;
  traceparent: string;
}

export function createTraceContext(sampled = true): TraceContextPair {
  const traceId = generateTraceId();
  const spanId = generateSpanId();
  const flags = sampled ? '01' : '00';
  return {
    traceId,
    spanId,
    traceparent: `00-${traceId}-${spanId}-${flags}`,
  };
}

export function extractTraceId(traceparent: string | null | undefined): string | undefined {
  if (!traceparent) {
    return undefined;
  }
  const parts = traceparent.trim().split('-');
  if (parts.length !== 4 || parts[1]?.length !== 32) {
    return undefined;
  }
  return parts[1];
}

/**
 * 生成符合后端 oss-minio.md 要求的 Idempotency-Key（1~128 位可见 ASCII，无空格）
 */
export function generateIdempotencyKey(prefix = 'eagle'): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${randomHex(8)}`;
}
