// Product pages through the gateway, non-stop, while the chaos script kills the services behind it.
// Every response is classified here and logged as one line; the chaos script audits the lines.
//
//   complete      200, price and stock present and correct
//   degraded      200, something is missing or stale, and the response says exactly what
//   fallback      503 from the gateway's fallback, as a problem document with code catalog_unavailable
//   anything else is a violation: a wrong value, a 200 that hides a missing part, another status, a timeout
import http from 'k6/http';
import { sleep } from 'k6';

const TARGET = __ENV.TARGET || 'http://gateway:8080';
const KEYCLOAK = __ENV.KEYCLOAK || 'http://keycloak:8080/realms/storefront/protocol/openid-connect/token';
const SKUS = ['KB-100', 'MS-200', 'MN-270', 'MN-340', 'HS-050', 'SP-020', 'WC-108', 'DK-001', 'CB-003', 'ST-001', 'SS-512', 'SS-1TB'];
const WAREHOUSES = ['IST-1', 'ANK-2', 'IZM-1'];

export const options = {
  vus: parseInt(__ENV.VUS || '30', 10),
  duration: __ENV.DURATION || '90s',
  gracefulStop: '15s',
};

// The same made-up data the two services compute (Java's String.hashCode), so a wrong value is caught.
function javaHash(s) {
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0;
  return h;
}
const floorMod = (a, b) => ((a % b) + b) % b;
const priceOf = (sku) => (1000 + floorMod(javaHash(sku), 50000)) / 100;
const stockOf = (sku) => { const h = floorMod(javaHash(sku), 1000); return { available: h % 40, warehouse: WAREHOUSES[h % 3] }; };

export function setup() {
  const res = http.post(KEYCLOAK, { grant_type: 'password', client_id: 'storefront-cli', username: 'alice', password: 'alice-demo-only' });
  if (res.status !== 200) throw new Error(`token: ${res.status} ${res.body}`);
  return { token: res.json('access_token') };
}

function classify(res, sku) {
  if (res.status === 0) return 'timeout';
  if (res.status === 503) {
    try { return res.json('code') === 'catalog_unavailable' ? 'fallback' : 'raw503'; } catch (e) { return 'raw503'; }
  }
  if (res.status !== 200) return `status${res.status}`;
  let page;
  try { page = res.json(); } catch (e) { return 'notjson'; }
  const degraded = page.degraded || [];
  const expected = [];
  if (page.price === null) expected.push('price');
  else if (page.price.stale) expected.push('price-stale');
  if (page.stock === null) expected.push('stock');
  if (JSON.stringify(degraded) !== JSON.stringify(expected)) return 'inconsistent';
  if (page.price !== null && Math.abs(page.price.amount - priceOf(sku)) > 0.001) return 'wrongprice';
  if (page.stock !== null) {
    const stock = stockOf(sku);
    if (page.stock.available !== stock.available || page.stock.warehouse !== stock.warehouse) return 'wrongstock';
  }
  return degraded.length === 0 ? 'complete' : 'degraded';
}

export default function (data) {
  const sku = SKUS[Math.floor(Math.random() * SKUS.length)];
  const res = http.get(`${TARGET}/api/products/${sku}`, { headers: { Authorization: `Bearer ${data.token}` }, timeout: '10s' });
  console.log(`R ${classify(res, sku)} ${Math.round(res.timings.duration)} ${Math.round(Date.now() / 1000)}`);
  sleep(0.05);
}
