import http from 'k6/http';
import exec from 'k6/execution';
import { Rate } from 'k6/metrics';

const invalidResponse = new Rate('catalog_invalid_response');
const base = (__ENV.CATALOG_BASE_URL || '').replace(/\/+$/, '');
const catalog = base + '/api/v1/products';

function phase(rate, duration, startTime) {
  return {
    executor: 'constant-arrival-rate',
    rate,
    timeUnit: '1s',
    duration,
    startTime,
    preAllocatedVUs: rate,
    maxVUs: rate * 2,
    gracefulStop: '5s',
  };
}

export const options = {
  scenarios: {
    warmup: phase(10, '2m', '0s'),
    step: phase(25, '5m', '2m5s'),
    baseline: phase(50, '10m', '7m10s'),
    recovery: phase(10, '2m', '17m15s'),
  },
  thresholds: {
    'http_req_duration{scenario:baseline}': ['p(95)<=500'],
    'catalog_invalid_response{scenario:baseline}': ['rate<0.01'],
    dropped_iterations: ['count<1'],
    'http_req_duration{scenario:baseline,endpoint:list}': ['p(95)<=500'],
    'http_req_duration{scenario:baseline,endpoint:detail}': ['p(95)<=500'],
  },
};

function read(path, endpoint) {
  const response = http.get(catalog + path, {
    redirects: 0,
    timeout: '5s',
    tags: { endpoint, name: endpoint },
  });
  if (response.status !== 200) return null;
  try {
    return response.json();
  } catch {
    return null;
  }
}

export function setup() {
  if (!/^https?:\/\/[^/]+$/.test(base) || __ENV.CATALOG_LOAD_CONFIRM !== 'staging') {
    throw new Error('Provide the isolated staging origin and set CATALOG_LOAD_CONFIRM=staging.');
  }
  const page = read('?limit=50', 'setup');
  if (!Array.isArray(page?.items) || page.items.length < 2 || !page.nextCursor) {
    throw new Error('Stage more than 50 published products before running the load check.');
  }
  return { items: page.items, cursor: page.nextCursor };
}

export default function ({ items, cursor }) {
  const iteration = exec.scenario.iterationInTest;
  const product = items[Math.floor(iteration / 10) % items.length];
  const slot = iteration % 10;
  if (slot < 3) {
    const detail = read('/' + encodeURIComponent(product.slug), 'detail');
    invalidResponse.add(detail?.slug !== product.slug, { endpoint: 'detail' });
    return;
  }
  let query = '?limit=50';
  if (slot === 3) query += '&cursor=' + encodeURIComponent(cursor);
  if (slot >= 6) query = '?limit=20&q=' + encodeURIComponent(product.name.slice(0, 12));
  const page = read(query, 'list');
  invalidResponse.add(!Array.isArray(page?.items), { endpoint: 'list' });
}
