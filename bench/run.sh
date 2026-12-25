#!/usr/bin/env bash
# Virtual threads against platform threads, in the situation where the difference shows:
# every request waits for a slow downstream call.
#
# Two catalog-service containers from the same image: one with spring.threads.virtual.enabled=true,
# one with 200 Tomcat platform threads (Spring Boot's default pool size). pricing-service is told to
# take PRICING_LATENCY_MS per call. For each number of clients the two are measured one after the
# other, ROUNDS times, and the table shows the median round.
set -euo pipefail
cd "$(dirname "$0")/.."

DURATION=${DURATION:-30}
ROUNDS=${ROUNDS:-3}
PRICING_LATENCY_MS=${PRICING_LATENCY_MS:-200}
CLIENTS=${CLIENTS:-"100 400 800 1600"}
RESULTS="$PWD/bench/results"
mkdir -p "$RESULTS"
rm -f "$RESULTS"/*.json

# The bulkhead would cap both variants at the same number of calls in flight; this run is about threads.
export PRICING_BULKHEAD=100000
export TRACING_SAMPLING=0

inside() { docker compose exec -T "$@"; }
k6() {  # name target vus
  docker run --rm --network storefront_default -v "$PWD/bench:/scripts:ro" -v "$RESULTS:/results" \
    -e NAME="$1" -e TARGET="$2" -e VUS="$3" -e DURATION="${DURATION}s" grafana/k6:1.2.3 run --quiet /scripts/load.js >/dev/null
}
threads() {  # service → peak number of live platform threads since the JVM started
  inside "$1" wget -qO- http://localhost:8080/actuator/metrics/jvm.threads.peak | python3 -c 'import json,sys; print(int(json.load(sys.stdin)["measurements"][0]["value"]))'
}

docker compose --profile bench down -v --remove-orphans >/dev/null 2>&1 || true
docker compose --profile bench up -d --build --wait >/dev/null 2>&1
inside pricing wget -qO- --header 'Content-Type: application/json' --post-data "{\"latencyMs\":$PRICING_LATENCY_MS}" http://localhost:8080/admin/faults >/dev/null
echo "stack up; pricing-service takes $PRICING_LATENCY_MS ms per call; warming up" >&2
DURATION=10 k6 warmup-virtual http://catalog-a:8080 50
DURATION=10 k6 warmup-platform http://catalog-platform:8080 50

for clients in $CLIENTS; do
  for round in $(seq 1 "$ROUNDS"); do
    echo "  $clients clients, round $round" >&2
    k6 "virtual-$clients-$round" http://catalog-a:8080 "$clients"
    k6 "platform-$clients-$round" http://catalog-platform:8080 "$clients"
  done
done
virtual_threads=$(threads catalog-a)
platform_threads=$(threads catalog-platform)

python3 - "$RESULTS" "$ROUNDS" "$DURATION" "$PRICING_LATENCY_MS" "$virtual_threads" "$platform_threads" $CLIENTS > "$RESULTS/summary.md" <<'PY'
import json, statistics, sys, datetime, platform
results, rounds, duration, latency, vt, pt = sys.argv[1], int(sys.argv[2]), sys.argv[3], sys.argv[4], sys.argv[5], sys.argv[6]
clients = sys.argv[7:]

def run(mode, n, r):
    m = json.load(open(f"{results}/{mode}-{n}-{r}.json"))["metrics"]
    count = lambda name: m[name]["values"]["count"] if name in m else 0
    d = m["http_req_duration"]["values"]
    return {"rps": m["http_reqs"]["values"]["rate"], "p50": d["med"], "p95": d["p(95)"], "p99": d["p(99)"],
            "complete": count("pages_complete"), "degraded": count("pages_degraded"), "failed": count("pages_failed")}

print("# Benchmark\n")
print(f"Product pages from one catalog-service instance while pricing-service takes {latency} ms per call. "
      f"{duration} s per run, {rounds} rounds, virtual and platform measured alternately; each cell is the median round "
      f"(range of the rounds in brackets). {datetime.date.today()}, {platform.system()} {platform.machine()}.\n")
print("| Clients | Threads | Pages/s | p50 ms | p95 ms | p99 ms | Degraded or failed pages |")
print("|---:|---|---:|---:|---:|---:|---:|")
for n in clients:
    for mode, label in (("virtual", "virtual"), ("platform", "platform (200)")):
        runs = [run(mode, n, r) for r in range(1, rounds + 1)]
        rps = [x["rps"] for x in runs]
        med = sorted(runs, key=lambda x: x["rps"])[len(runs) // 2]
        total = sum(x["complete"] + x["degraded"] + x["failed"] for x in runs)
        bad = sum(x["degraded"] + x["failed"] for x in runs)
        print(f"| {n} | {label} | {med['rps']:.0f} ({min(rps):.0f}–{max(rps):.0f}) | {med['p50']:.0f} | {med['p95']:.0f} | {med['p99']:.0f} | "
              f"{bad} of {total} |")
print(f"\nPeak number of platform threads in the JVM over the whole benchmark: {vt} with virtual threads, {pt} with the platform-thread pool.")
PY
cat "$RESULTS/summary.md"
grep -q "| 0 of" "$RESULTS/summary.md" || echo "note: some runs had degraded pages; see the table" >&2
