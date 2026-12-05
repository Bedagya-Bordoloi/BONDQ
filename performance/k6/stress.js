import http from 'k6/http';
import { check, sleep } from 'k6';
import { BASE_URL } from './config.js';
import { LIFECYCLE_PAYLOAD, OPTIMIZATION_PAYLOAD } from './payloads.js';

export const options = {
  stages: [
    { duration: '5s', target: 10 },
    { duration: '10s', target: 40 },
    { duration: '5s', target: 0 },
  ],
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{kind:valid}': ['p(95)<250'],
    'http_req_duration{kind:invalid}': ['p(95)<250'],
  },
};

const VALID_HDR = { headers: { 'Content-Type': 'application/json' }, tags: { kind: 'valid' } };
const INVALID_HDR = {
  headers: { 'Content-Type': 'application/json' },
  tags: { kind: 'invalid' },
  responseCallback: http.expectedStatuses(400),
};

export default function () {
  check(http.post(`${BASE_URL}/api/v1/lifecycle/simulate`, LIFECYCLE_PAYLOAD, VALID_HDR), {
    'lifecycle ok': (r) => r.status === 200,
  });
  check(http.post(`${BASE_URL}/api/v1/optimization/run`, OPTIMIZATION_PAYLOAD, VALID_HDR), {
    'optimization ok': (r) => r.status === 200,
  });
  // Intentional invalid payload check (400 expected, separated from server failures)
  check(http.post(`${BASE_URL}/api/v1/lifecycle/simulate`, '{"instrumentId":"IN0020250010","faceValuePurchased":-10}', INVALID_HDR), {
    'invalid rejected 400': (r) => r.status === 400,
  });
  sleep(0.02);
}
