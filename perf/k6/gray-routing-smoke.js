import http from 'k6/http';
import { check, sleep } from 'k6';
import { BASE_URL, BEARER_TOKEN } from './lib/config.js';

const CANARY_TAG = (__ENV.GRAY_TAG || 'canary').trim();
const PROBE_PATH = __ENV.TARGET_PATH || (BEARER_TOKEN ? '/system/users?page=0&size=1' : '/.well-known/openid-configuration');

export const options = {
  scenarios: {
    baseline: {
      executor: 'constant-vus',
      vus: 5,
      duration: '20s',
      exec: 'runBaseline',
    },
    canary: {
      executor: 'constant-vus',
      vus: 5,
      duration: '20s',
      exec: 'runCanary',
    },
  },
  thresholds: {
    'http_req_failed{lane:baseline}': ['rate<0.01'],
    'http_req_failed{lane:canary}': ['rate<0.01'],
    'http_req_duration{lane:baseline}': ['p(95)<250'],
    'http_req_duration{lane:canary}': ['p(95)<250'],
  },
};

function sendProbe(lane, headers) {
  if (BEARER_TOKEN) {
    headers.Authorization = `Bearer ${BEARER_TOKEN}`;
  }
  const res = http.get(`${BASE_URL}${PROBE_PATH}`, {
    headers,
    tags: { lane },
  });
  check(res, {
    [`${lane} status 200`]: (r) => r.status === 200,
    [`${lane} returns X-Request-Id`]: (r) => Boolean(r.headers['X-Request-Id']),
    [`${lane} returns X-Trace-Id`]: (r) => Boolean(r.headers['X-Trace-Id']),
  });
  sleep(0.2);
}

export function runBaseline() {
  sendProbe('baseline', {
    'X-Request-Id': `k6-base-${__VU}-${__ITER}`,
  });
}

export function runCanary() {
  sendProbe('canary', {
    'X-Request-Id': `k6-gray-${__VU}-${__ITER}`,
    'X-Eagle-Gray': CANARY_TAG,
  });
}
