import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter } from 'k6/metrics';
import { BASE_URL, TARGET_PATH, buildHeaders, assertJsonError } from './lib/config.js';

const rateLimitedHits = new Counter('eagle_rate_limited_429_total');

export const options = {
  scenarios: {
    burst: {
      executor: 'constant-arrival-rate',
      rate: 40,
      timeUnit: '1s',
      duration: '10s',
      preAllocatedVUs: 20,
      maxVUs: 40,
    },
  },
  thresholds: {
    eagle_rate_limited_429_total: ['count>0'],
  },
};

export default function () {
  const res = http.get(`${BASE_URL}${TARGET_PATH}`, {
    headers: buildHeaders(),
    responseCallback: http.expectedStatuses(200, 401, 403, 404, 429),
  });

  if (res.status === 429) {
    rateLimitedHits.add(1);
    assertJsonError(res, 429);
  } else {
    check(res, {
      'non-429 status is expected': (r) => [200, 401, 403, 404].includes(r.status),
    });
  }

  sleep(0.05);
}
