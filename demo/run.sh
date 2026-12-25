#!/usr/bin/env bash
# Guided demo: builds and starts the gateway, two catalog instances, pricing, inventory, the config
# server, Redis, Keycloak and Jaeger, walks through the main behaviours and checks each one.
# Needs only Docker. The first run builds five images (several minutes); later runs take about three.
set -euo pipefail
cd "$(dirname "$0")/.."

STATE="$PWD/.demo-state"   # inside the project: Docker Desktop/Colima only share the home directory
rm -rf "$STATE" && mkdir -p "$STATE/config-overrides"
export CONFIG_OVERRIDES="$STATE/config-overrides"
py() {  # phase first-step-number
  docker run --rm --network storefront_default -v "$PWD/demo:/demo:ro" -v "$STATE:/tmp" -w /demo \
    -e DEMO_STEP="$2" python:3.13-alpine python -u demo.py "$1"
}
quiet() { "$@" >/dev/null 2>&1; }

echo "Building and starting the gateway, 2× catalog, pricing, inventory, config server, Redis, Keycloak and Jaeger…"
quiet docker compose --profile bench down -v --remove-orphans
quiet docker compose up -d --build --wait
py basics 1

quiet docker compose kill -s KILL catalog-a
py one_instance_down 8

quiet docker compose kill -s KILL catalog-b
py all_instances_down 9
quiet docker compose start catalog-a catalog-b
py instances_back 9

quiet docker compose stop redis
py redis_down 10
quiet docker compose start redis

# The config server reads this directory after the repository's own files, so the value here wins.
printf 'gateway:\n  rate-limit:\n    replenish-rate: 1\n    burst-capacity: 5\n' > "$STATE/config-overrides/gateway.yml"
py config_refresh 11
rm -rf "$STATE"
echo "Explore: traces http://localhost:16687 · requests.http · stop → make down"
