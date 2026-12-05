import http from 'k6/http';
import { check, sleep } from 'k6';
import { BASE_URL, DEFAULT_THRESHOLDS } from './config.js';
import { PRICE_PAYLOAD } from './payloads.js';

export const options = {
  vus: 6,
  duration: '20s',
  thresholds: DEFAULT_THRESHOLDS,
};

const JSON_HDR = { headers: { 'Content-Type': 'application/json' } };

export default function () {
  check(http.get(`${BASE_URL}/v1/dashboard/scenarios`), { 'scenarios 200': (r) => r.status === 200 });
  check(http.post(`${BASE_URL}/v1/bonds/price`, PRICE_PAYLOAD, JSON_HDR), { 'price 200': (r) => r.status === 200 });
  sleep(0.1);
}
