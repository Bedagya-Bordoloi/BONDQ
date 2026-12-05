import http from 'k6/http';
import { check, group } from 'k6';
import { BASE_URL, DEFAULT_THRESHOLDS } from './config.js';
import { PRICE_PAYLOAD, LIFECYCLE_PAYLOAD, CREDIT_PAYLOAD, OPTIMIZATION_PAYLOAD } from './payloads.js';

export const options = {
  vus: 2,
  iterations: 6,
  thresholds: DEFAULT_THRESHOLDS,
};

const JSON_HDR = { headers: { 'Content-Type': 'application/json' } };

export default function () {
  group('health_and_market_data', () => {
    check(http.get(`${BASE_URL}/actuator/health`), { 'health 200': (r) => r.status === 200 });
    check(http.get(`${BASE_URL}/api/v1/market-data/status`), { 'md status 200': (r) => r.status === 200 });
    check(http.get(`${BASE_URL}/api/v1/instruments`), { 'instruments 200': (r) => r.status === 200 });
  });

  group('pricing_and_dashboard', () => {
    check(http.get(`${BASE_URL}/v1/dashboard/summary`), { 'summary 200': (r) => r.status === 200 });
    check(http.get(`${BASE_URL}/v1/dashboard/scenarios`), { 'scenarios 200': (r) => r.status === 200 });
    check(http.post(`${BASE_URL}/v1/bonds/price`, PRICE_PAYLOAD, JSON_HDR), { 'price 200': (r) => r.status === 200 });
  });

  group('lifecycle_credit_portfolio', () => {
    check(http.post(`${BASE_URL}/api/v1/lifecycle/simulate`, LIFECYCLE_PAYLOAD, JSON_HDR), { 'lifecycle 200': (r) => r.status === 200 });
    check(http.post(`${BASE_URL}/api/v1/credit/analyze`, CREDIT_PAYLOAD, JSON_HDR), { 'credit 200': (r) => r.status === 200 });
    check(http.get(`${BASE_URL}/api/v1/portfolios/DESK-INR-CORE/analytics`), { 'analytics 200': (r) => r.status === 200 });
    check(http.post(`${BASE_URL}/api/v1/optimization/run`, OPTIMIZATION_PAYLOAD, JSON_HDR), { 'opt 200': (r) => r.status === 200 });
  });
}
