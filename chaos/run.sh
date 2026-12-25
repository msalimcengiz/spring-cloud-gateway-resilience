#!/usr/bin/env bash
# Chaos test for the gateway platform.
#
# 30 clients ask for product pages through the gateway for DURATION seconds. Meanwhile, every 8
# seconds, one of pricing-service, inventory-service and the two catalog instances is SIGKILLed and
# started again; Redis is killed once; and once both catalog instances are killed together.
# The gateway is the thing under test and is never touched.
#
# Afterwards the script checks:
#   - every response was one of: a complete page, a degraded page that says what is missing,
#     or the gateway's 503 fallback; nothing else (no other status, no raw error, no timeout)
#   - no page showed a wrong price or stock, and no page hid a missing part
#   - no request took longer than the gateway's time limit
#   - the gateway's circuit breaker did open (the fallback was not only timeouts)
#   - the gateway process was never restarted and is healthy
#   - once everything is running again, pages are complete again
set -euo pipefail
trap 'echo "chaos/run.sh failed at line $LINENO" >&2' ERR
cd "$(dirname "$0")/.."

DURATION=${DURATION:-90}
MAX_MS=${MAX_MS:-4500}   # the gateway's time limit is 4 s; the rest is the fallback itself and the network
RESULTS="$PWD/chaos/results"
STATE="$PWD/.chaos-state"
mkdir -p "$RESULTS"
rm -rf "$STATE" && mkdir -p "$STATE/config-overrides"
# One user sends everything here, so the per-user rate limit is lifted for this run (through the config server).
printf 'gateway:\n  rate-limit:\n    replenish-rate: 100000\n    burst-capacity: 100000\n' > "$STATE/config-overrides/gateway.yml"
export CONFIG_OVERRIDES="$STATE/config-overrides"

docker compose --profile bench down -v --remove-orphans >/dev/null 2>&1 || true
docker compose up -d --build --wait >/dev/null 2>&1
gateway=$(docker compose ps -q gateway)
started_at=$(docker inspect -f '{{.State.StartedAt}}' "$gateway")
echo "stack up; load for ${DURATION}s"

: > "$RESULTS/log.txt"
docker run --rm --network storefront_default -v "$PWD/chaos:/scripts:ro" \
  -e DURATION="${DURATION}s" grafana/k6:1.2.3 run --quiet /scripts/load.js \
  2> >(grep -oE 'R [a-z0-9]+ [0-9]+ [0-9]+' > "$RESULTS/log.txt") &
load=$!
sleep 8   # a few seconds of normal traffic first

kills=0 redis_killed=no both_killed=no
start=$SECONDS
victims=(pricing inventory catalog-a pricing inventory catalog-b)
bounce() {  # service seconds-down
  docker compose kill -s KILL "$1" >/dev/null 2>&1 || return 0
  ( sleep "$2"; docker compose start "$1" >/dev/null 2>&1 || true ) &
}
while [ $((SECONDS - start)) -lt $((DURATION - 20)) ]; do
  elapsed=$((SECONDS - start))
  if [ "$redis_killed" = no ] && [ $elapsed -gt $((DURATION / 4)) ]; then
    echo "killing Redis"; bounce redis 5; redis_killed=yes
  elif [ "$both_killed" = no ] && [ $elapsed -gt $((DURATION / 2)) ]; then
    echo "killing both catalog instances"; bounce catalog-a 6; bounce catalog-b 6; both_killed=yes
    sleep 12   # let them come back before the next kill
  else
    victim=${victims[$((kills % ${#victims[@]}))]}
    echo "killing $victim"; bounce "$victim" 3; kills=$((kills + 1))
  fi
  sleep 8
done
wait "$load" || true
wait
echo "load finished; $kills single kills, Redis: $redis_killed, both catalog instances: $both_killed"

# Recovery: everything is running again; within two minutes 30 pages in a row must be complete.
# The loop below is the check; a service that needs longer than compose is willing to wait is not a failure yet.
docker compose up -d --wait >/dev/null 2>&1 || { echo "not everything healthy yet:"; docker compose ps -a --format '  {{.Name}}: {{.Status}}'; }
recovered=no
for _ in $(seq 1 24); do
  docker run --rm --network storefront_default -v "$PWD/chaos:/scripts:ro" -e DURATION=2s -e VUS=1 grafana/k6:1.2.3 run --quiet /scripts/load.js \
    2>&1 | grep -oE 'R [a-z0-9]+ [0-9]+ [0-9]+' > "$RESULTS/recovery.txt" || true
  if [ -s "$RESULTS/recovery.txt" ] && ! grep -qv '^R complete ' "$RESULTS/recovery.txt"; then recovered=yes; break; fi
  sleep 8
done

docker compose exec -T gateway wget -qO- http://localhost:8081/actuator/prometheus > "$RESULTS/gateway-metrics.txt"
health=$(docker compose exec -T gateway wget -qO- http://localhost:8081/actuator/health/readiness || true)
now_started=$(docker inspect -f '{{.State.StartedAt}}' "$gateway")
restarts=$(docker inspect -f '{{.RestartCount}}' "$gateway")

python3 - "$RESULTS" "$DURATION" "$MAX_MS" "$kills" "$recovered" "$started_at" "$now_started" "$restarts" "$health" > "$RESULTS/chaos.md" <<'PY'
import collections, datetime, platform, re, sys
results, duration, max_ms, kills, recovered, started, now_started, restarts, health = sys.argv[1:]
rows = [l.split() for l in open(f"{results}/log.txt") if l.startswith("R ")]
kinds = collections.Counter(r[1] for r in rows)
times = sorted(int(r[2]) for r in rows)
pct = lambda p: times[min(len(times) - 1, int(len(times) * p))] if times else 0
allowed = {"complete", "degraded", "fallback"}
metrics = open(f"{results}/gateway-metrics.txt").read()
m = re.search(r'resilience4j_circuitbreaker_not_permitted_calls_total\{[^}]*name="catalog"[^}]*\} ([0-9.eE+]+)', metrics)
not_permitted = int(float(m.group(1))) if m else 0
slow = sum(1 for t in times if t > int(max_ms))
other = {k: v for k, v in kinds.items() if k not in allowed}

checks = [
    ("Responses that were neither a page nor the gateway's fallback", sum(v for k, v in other.items() if k.startswith("status") or k in ("raw503", "notjson", "timeout"))),
    ("Pages with a wrong price or stock", kinds["wrongprice"] + kinds["wrongstock"]),
    ("Pages that hid a missing or stale part", kinds["inconsistent"]),
    (f"Requests slower than {max_ms} ms", slow),
    ("Gateway restarts", int(restarts) + (0 if started == now_started else 1)),
    ("Gateway not ready at the end", 0 if '"UP"' in health else 1),
    ("Circuit never opened at the gateway", 0 if not_permitted > 0 else 1),
    ("Pages not complete again after recovery", 0 if recovered == "yes" else 1),
]
print(f"{duration} s of product pages from 30 clients through the gateway while pricing-service, inventory-service and the catalog "
      f"instances were SIGKILLed {kills} times one at a time, both catalog instances once together, and Redis once. "
      f"{datetime.date.today()}, {platform.system()} {platform.machine()}.\n")
print("| | |\n|---|---:|")
print(f"| Requests | {len(rows)} |")
print(f"| Complete pages | {kinds['complete']} |")
print(f"| Degraded pages (price missing or stale, or stock missing; said so in the response) | {kinds['degraded']} |")
print(f"| Gateway fallback (503 catalog_unavailable) | {kinds['fallback']} |")
print(f"| of which answered by the open circuit without calling the backend | {not_permitted} |")
print(f"| Response time p50 / p95 / p99 / max | {pct(0.5)} / {pct(0.95)} / {pct(0.99)} / {times[-1] if times else 0} ms |")
# Counts favour the fallback, which answers in milliseconds, so the same story by the clock:
seconds = collections.defaultdict(collections.Counter)
for r in rows:
    seconds[r[3]][r[1]] += 1
best = collections.Counter("complete" if c["complete"] else "degraded" if c["degraded"] else "fallback" for c in seconds.values())
print(f"| Seconds with complete pages / only degraded pages / only the fallback | {best['complete']} / {best['degraded']} / {best['fallback']} of {len(seconds)} |")
if other:
    print(f"| Other outcomes | {dict(other)} |")
print("\n| Check | Violations |\n|---|---:|")
for name, count in checks:
    print(f"| {name} | {count} |")
failed = any(count for _, count in checks) or not rows
print(f"\n**Result: {'FAIL' if failed else 'PASS'}**")
sys.exit(1 if failed else 0)
PY
status=$?
cat "$RESULTS/chaos.md"
rm -rf "$STATE"
exit $status
