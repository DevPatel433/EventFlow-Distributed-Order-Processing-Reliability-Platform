// k6 load test: realistic order flow with duplicate retries and end-to-end completion latency.
//   k6 run -e BASE_URL=http://localhost:8080 load-tests/order-flow.js
// Record results in docs/BENCHMARKS.md. Do not quote numbers you did not measure.
import http from 'k6/http';
import encoding from 'k6/encoding';
import { check, sleep } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';
import { uuidv4 } from 'https://jslib.k6.io/k6-utils/1.4.0/index.js';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const SKU = 'K6-SKU';
const auth = (u, p) => ({ Authorization: `Basic ${encoding.b64encode(`${u}:${p}`)}` });
const ALICE = auth('alice', __ENV.ALICE_PASSWORD || 'alice-dev-password');
const ADMIN = auth('admin', __ENV.ADMIN_PASSWORD || 'admin-dev-password');

const endToEnd = new Trend('order_end_to_end_ms', true);
const terminalReached = new Rate('order_reached_terminal_state');
const replays = new Counter('idempotent_replays');

export const options = {
  scenarios: {
    ramp: {
      executor: 'ramping-arrival-rate',
      startRate: 10, timeUnit: '1s', preAllocatedVUs: 50, maxVUs: 400,
      stages: [
        { target: 50, duration: '1m' },
        { target: 100, duration: '3m' },
        { target: 0, duration: '30s' },
      ],
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{name:create_order}': ['p(95)<500'],
    order_reached_terminal_state: ['rate>0.99'],
  },
};

export function setup() {
  // Plenty of stock so the test measures throughput, not stock-outs.
  const res = http.put(`${BASE}/api/v1/inventory/${SKU}`,
    JSON.stringify({ available: 5000000, unitPrice: '9.99' }),
    { headers: { 'Content-Type': 'application/json', ...ADMIN } });
  check(res, { 'stock seeded': (r) => r.status === 200 });
}

export default function () {
  const key = uuidv4();
  const body = JSON.stringify({ items: [{ sku: SKU, quantity: 1 }] });
  const headers = { 'Content-Type': 'application/json', 'Idempotency-Key': key, ...ALICE };
  const started = Date.now();

  const created = http.post(`${BASE}/api/v1/orders`, body, { headers, tags: { name: 'create_order' } });
  if (!check(created, { 'created 201': (r) => r.status === 201 })) return;
  const id = created.json('id');

  // ~10% of clients retry the same request (timeout/double-click): must be replayed, never duplicated.
  if (Math.random() < 0.1) {
    const again = http.post(`${BASE}/api/v1/orders`, body, { headers, tags: { name: 'create_order_retry' } });
    if (check(again, { 'replayed 200 same id': (r) => r.status === 200 && r.json('id') === id })) replays.add(1);
  }

  // Poll until terminal to measure end-to-end (accepted -> CONFIRMED/PAYMENT_FAILED/REJECTED).
  let done = false;
  for (let i = 0; i < 60 && !done; i++) {
    const r = http.get(`${BASE}/api/v1/orders/${id}`, { headers: ALICE, tags: { name: 'get_order' } });
    const s = r.json('status');
    done = s === 'CONFIRMED' || s === 'PAYMENT_FAILED' || s === 'REJECTED';
    if (!done) sleep(0.25);
  }
  terminalReached.add(done);
  if (done) endToEnd.add(Date.now() - started);
}
