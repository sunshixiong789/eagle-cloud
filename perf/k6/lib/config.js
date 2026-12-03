import { check } from 'k6';

export const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
export const GRAY_TAG = (__ENV.GRAY_TAG || '').trim();
export const BEARER_TOKEN = (__ENV.BEARER_TOKEN || '').trim();
export const TARGET_PATH = __ENV.TARGET_PATH || '/login';

export function buildHeaders(extra = {}) {
  const headers = {
    'X-Request-Id': `k6-${__VU}-${__ITER}-${Date.now()}`,
  };
  if (GRAY_TAG) {
    headers['X-Eagle-Gray'] = GRAY_TAG;
  }
  if (BEARER_TOKEN) {
    headers.Authorization = `Bearer ${BEARER_TOKEN}`;
  }
  return Object.assign(headers, extra);
}

export function assertJsonError(res, expectedStatus) {
  return check(res, {
    [`status is ${expectedStatus}`]: (r) => r.status === expectedStatus,
    'has ErrorResult fields': (r) => {
      try {
        const body = r.json();
        return body && body.status === expectedStatus && Boolean(body.message);
      } catch (_) {
        return false;
      }
    },
  });
}
