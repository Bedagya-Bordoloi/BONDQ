import http from 'k6/http';
import { check, sleep } from 'k6';
import { BASE_URL, DEFAULT_THRESHOLDS } from './config.js';
import { PRICE_PAYLOAD, LIFECYCLE_PAYLOAD, CREDIT_PAYLOAD, OPTIMIZATION_PAYLOAD } from './payloads.js';

export const options = {
  stages: [
    { duration: '5s', target: 8 },
    { duration: '15s', target: 16 },
    { duration: '5s', target: 0 },
  ],
  thresholds: DEFAULT_THRESHOLDS,
};

const JSON_HDR = { headers: { 'Content-Type': 'application/json' } };

export default function () {
  const r1 = http.get(`${BASE_URL}/api/v1/instruments`);
  check(r1, { 'instruments 200': (r) => r.status === 200 });

  const r2 = http.post(`${BASE_URL}/v1/bonds/price`, PRICE_PAYLOAD, JSON_HDR);
  check(r2, { 'price 200': (r) => r.status === 200 });

  const r3 = http.post(`${BASE_URL}/api/v1/lifecycle/simulate`, LIFECYCLE_PAYLOAD, JSON_HDR);
  check(r3, { 'lifecycle 200': (r) => r.status === 200 });

  const r4 = http.post(`${BASE_URL}/api/v1/credit/analyze`, CREDIT_PAYLOAD, JSON_HDR);
  check(r4, { 'credit 200': (r) => r.status === 200 });

  const r5 = http.post(`${BASE_URL}/api/v1/optimization/run`, OPTIMIZATION_PAYLOAD, JSON_HDR);
  check(r5, { 'opt 200': (r) => r.status === 200 });

  sleep(0.05);
}
