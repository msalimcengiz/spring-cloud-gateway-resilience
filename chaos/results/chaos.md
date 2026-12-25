90 s of product pages from 30 clients through the gateway while pricing-service, inventory-service and the catalog instances were SIGKILLed 5 times one at a time, both catalog instances once together, and Redis once. 2026-12-25, Darwin arm64.

| | |
|---|---:|
| Requests | 31154 |
| Complete pages | 7429 |
| Degraded pages (price missing or stale, or stock missing; said so in the response) | 12484 |
| Gateway fallback (503 catalog_unavailable) | 11241 |
| of which answered by the open circuit without calling the backend | 11178 |
| Response time p50 / p95 / p99 / max | 14 / 120 / 360 / 2117 ms |
| Seconds with complete pages / only degraded pages / only the fallback | 34 / 34 / 20 of 88 |

| Check | Violations |
|---|---:|
| Responses that were neither a page nor the gateway's fallback | 0 |
| Pages with a wrong price or stock | 0 |
| Pages that hid a missing or stale part | 0 |
| Requests slower than 4500 ms | 0 |
| Gateway restarts | 0 |
| Gateway not ready at the end | 0 |
| Circuit never opened at the gateway | 0 |
| Pages not complete again after recovery | 0 |

**Result: PASS**
