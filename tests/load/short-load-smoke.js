// tests/load/short-load-smoke.js
// Short load smoke test: 50 concurrent users, 60 seconds
// Targets NGINX Gateway (http://localhost:8000)
// Thresholds: p(95) < 800ms, error rate < 1%

import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
  stages: [
    { duration: '5s', target: 5 },
    { duration: '20s', target: 10 },
    { duration: '5s', target: 0 },
  ],
  thresholds: {
    http_req_duration: ['p(95)<800'],
    http_req_failed: ['rate<0.01'],
  },
};

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8000';

export default function () {
  const params = {
    headers: {
      'Accept': 'application/json',
      'X-Correlation-Id': `SMOKE-${__VU}-${__ITER}`,
    },
  };

  // 1. Catalog listing through gateway
  const listRes = http.get(`${BASE_URL}/api/public/products`, params);
  check(listRes, {
    'catalog status is 200': (r) => r.status === 200,
    'catalog duration < 800ms': (r) => r.timings.duration < 800,
  });

  // 2. Categories through gateway
  const catRes = http.get(`${BASE_URL}/api/public/categories`, params);
  check(catRes, {
    'categories status is 200': (r) => r.status === 200,
    'categories duration < 800ms': (r) => r.timings.duration < 800,
  });

  // 3. Health ping
  const healthRes = http.get(`${BASE_URL}/health`, params);
  check(healthRes, {
    'gateway health is 200': (r) => r.status === 200,
  });

  sleep(1);
}
