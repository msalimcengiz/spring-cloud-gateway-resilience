// VUS clients ask one catalog instance for product pages, back to back (closed model).
// The instance is called directly, not through the gateway: this measures the service's threading
// model, and the gateway's per-user rate limit would only get in the way.
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const TARGET = __ENV.TARGET || 'http://catalog-a:8080';
const KEYCLOAK = __ENV.KEYCLOAK || 'http://keycloak:8080/realms/storefront/protocol/openid-connect/token';
const NAME = __ENV.NAME || 'run';
const SKUS = ['KB-100', 'MS-200', 'MN-270', 'MN-340', 'HS-050', 'SP-020', 'WC-108', 'DK-001', 'CB-003', 'ST-001', 'SS-512', 'SS-1TB'];

export const options = {
  vus: parseInt(__ENV.VUS || '100', 10),
  duration: __ENV.DURATION || '30s',
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

const complete = new Counter('pages_complete');
const degraded = new Counter('pages_degraded');
const failed = new Counter('pages_failed');

export function setup() {
  const res = http.post(KEYCLOAK, { grant_type: 'password', client_id: 'storefront-cli', username: 'alice', password: 'alice-demo-only' });
  if (res.status !== 200) throw new Error(`token: ${res.status} ${res.body}`);
  return { token: res.json('access_token') };
}

export default function (data) {
  const sku = SKUS[Math.floor(Math.random() * SKUS.length)];
  const res = http.get(`${TARGET}/products/${sku}`, { headers: { Authorization: `Bearer ${data.token}` }, timeout: '30s' });
  if (res.status !== 200) failed.add(1);
  else if (res.json('degraded').length === 0) complete.add(1);
  else degraded.add(1);
}

export function handleSummary(data) {
  return { [`/results/${NAME}.json`]: JSON.stringify(data) };
}
