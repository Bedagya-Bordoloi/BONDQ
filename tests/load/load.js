// k6 HTTP load test: `make load-test` (app must be running on BASE_URL, default http://localhost:8080).
// Mix: 70% single price, 20% risk, 10% batch of 100. Thresholds fail the run on errors or slow p95.
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const HEADERS = { headers: { 'Content-Type': 'application/json' } };

export const options = {
  scenarios: {
    steady: { executor: 'constant-arrival-rate', rate: Number(__ENV.RATE || 200), timeUnit: '1s',
              duration: __ENV.DURATION || '60s', preAllocatedVUs: 50, maxVUs: 200 },
  },
  thresholds: {
    http_req_failed: ['rate<0.001'],
    'http_req_duration{kind:price}': ['p(95)<50'],
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
};

function terms(i) {
  const freqs = [1, 2, 4, 12];
  const dcs = ['ACT_360', 'ACT_365F', 'THIRTY_360_US', 'THIRTY_E_360', 'ACT_ACT_ISDA', 'ACT_ACT_ICMA'];
  return {
    bondId: `K6-${i}`, type: 'FIXED', couponRate: 0.04 + (i % 40) / 1000, frequency: freqs[i % 4],
    issueDate: '2024-01-15', maturityDate: `${2027 + (i % 25)}-01-15`, dayCount: dcs[i % 6],
    businessDayConvention: 'MODIFIED_FOLLOWING', calendar: 'NSE',
  };
}

export default function () {
  const i = Math.floor(Math.random() * 10000);
  const r = Math.random();
  if (r < 0.7) {
    const res = http.post(`${BASE}/v1/bonds/price`, JSON.stringify({ terms: terms(i), settlementDate: '2026-12-07', yield: 0.07 }),
      Object.assign({ tags: { kind: 'price' } }, HEADERS));
    check(res, { 'price 200': (x) => x.status === 200 });
  } else if (r < 0.9) {
    const res = http.post(`${BASE}/v1/bonds/risk`, JSON.stringify({ terms: terms(i), settlementDate: '2026-12-07', yield: 0.07 }),
      Object.assign({ tags: { kind: 'risk' } }, HEADERS));
    check(res, { 'risk 200': (x) => x.status === 200 });
  } else {
    const items = [];
    for (let k = 0; k < 100; k++) items.push({ terms: terms(i + k), settlementDate: '2026-12-07', yield: 0.065 });
    const res = http.post(`${BASE}/v1/batch/price`, JSON.stringify({ items }), Object.assign({ tags: { kind: 'batch' } }, HEADERS));
    check(res, { 'batch 200': (x) => x.status === 200 });
  }
}
