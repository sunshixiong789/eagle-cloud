import http from 'k6/http';
import { check, sleep } from 'k6';
import { BASE_URL, BEARER_TOKEN, buildHeaders, assertJsonError } from './lib/config.js';

export const options = {
  stages: [
    { duration: '15s', target: 10 },
    { duration: '45s', target: 30 },
    { duration: '15s', target: 0 },
  ],
  thresholds: {
    http_req_duration: ['p(95)<200', 'p(99)<500'],
    http_req_failed: ['rate<0.01'],
  },
};

export default function () {
  const health = http.get(`${BASE_URL}/actuator/health`, {
    headers: buildHeaders(),
    tags: { endpoint: 'gateway_health' },
  });
  check(health, {
    'health 200': (r) => r.status === 200,
    'health UP': (r) => r.json('status') === 'UP',
  });

  const oidc = http.get(`${BASE_URL}/.well-known/openid-configuration`, {
    headers: buildHeaders(),
    tags: { endpoint: 'oidc_discovery' },
  });
  check(oidc, {
    'oidc 200': (r) => r.status === 200,
    'has token_endpoint': (r) => Boolean(r.json('token_endpoint')),
  });

  const internalBlocked = http.get(`${BASE_URL}/internal/online-users`, {
    headers: buildHeaders(),
    tags: { endpoint: 'internal_blocked' },
    responseCallback: http.expectedStatuses(403),
  });
  assertJsonError(internalBlocked, 403);

  if (BEARER_TOKEN) {
    const users = http.get(`${BASE_URL}/system/users?page=0&size=10`, {
      headers: buildHeaders(),
      tags: { endpoint: 'system_users_list' },
    });
    check(users, {
      'system users 200': (r) => r.status === 200,
      'returns X-Trace-Id': (r) => Boolean(r.headers['X-Trace-Id']),
    });
  }

  sleep(0.5);
}
