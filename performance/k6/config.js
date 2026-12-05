export const BASE_URL = __ENV.BASE_URL || 'http://127.0.0.1:18082';

export const DEFAULT_THRESHOLDS = {
  http_req_failed: ['rate<0.01'],
  http_req_duration: ['p(95)<250', 'p(99)<500'],
};
