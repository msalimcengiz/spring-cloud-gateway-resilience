"""The guided demo. Runs inside the compose network; run.sh kills and restarts containers between phases."""

import json
import sys
import time
import urllib.parse
from concurrent.futures import ThreadPoolExecutor

from lib import done, http, note, ok, show, step, wait_until

GATEWAY = "http://gateway:8080"
GATEWAY_ADMIN = "http://gateway:8081"
PRICING = "http://pricing:8080"
INVENTORY = "http://inventory:8080"
JAEGER = "http://jaeger:16686"
KEYCLOAK = "http://keycloak:8080/realms/storefront/protocol/openid-connect/token"
STATE = "/tmp/tokens.json"


def login(username: str) -> str:
    """Password grant against Keycloak. The demo users come from deploy/keycloak/storefront-realm.json."""
    form = urllib.parse.urlencode({"grant_type": "password", "client_id": "storefront-cli",
                                   "username": username, "password": f"{username}-demo-only"}).encode()
    return http("POST", KEYCLOAK, raw=form, headers={"Content-Type": "application/x-www-form-urlencoded"}).json()["access_token"]


def tokens() -> dict[str, str]:
    try:
        return json.load(open(STATE))
    except FileNotFoundError:
        t = {u: login(u) for u in ("alice", "bob", "admin")}
        json.dump(t, open(STATE, "w"))
        return t


def get(path: str, user: str = "alice", timeout: float = 15):
    return http("GET", GATEWAY + path, headers={"Authorization": f"Bearer {tokens()[user]}"}, timeout=timeout)


def timed(path: str, user: str = "alice"):
    start = time.time()
    r = get(path, user)
    return r, time.time() - start


def faults(service: str, **settings) -> None:
    http("POST", service + "/admin/faults", body=settings)


def calls(service: str) -> int:
    return http("GET", service + "/admin/stats").json()["requests"]


def complete(r) -> bool:
    return r.status == 200 and r.json()["degraded"] == []


def basics() -> None:
    step("A request needs a token, and the token travels with it")
    r = http("GET", GATEWAY + "/api/products/KB-100")
    ok(r.status == 401, "no token → 401 at the gateway")
    r = get("/api/products/KB-100")
    show(r)
    ok(complete(r) and r.json()["price"] and r.json()["stock"], "with a Keycloak token → the product, its price (HTTP) and its stock (gRPC)")
    who = get("/api/whoami").json()
    ok(who["user"] == "alice" and who["roles"] == ["ROLE_CUSTOMER"],
       f"catalog-service validated the same token again and sees {who['user']} with {who['roles']}")

    step("One request, four services, one trace")
    trace_id = get("/api/products/MS-200").headers["x-trace-id"]
    note(f"X-Trace-Id: {trace_id}")

    def services():
        r = http("GET", f"{JAEGER}/api/traces/{trace_id}")
        if r.status != 200 or not r.json().get("data"):
            return set()
        return {p["serviceName"] for p in r.json()["data"][0]["processes"].values()}
    seen = wait_until(services, lambda s: len(s) >= 4, timeout=30)
    ok(seen == {"gateway", "catalog-service", "pricing-service", "inventory-service"}, f"Jaeger has spans from {sorted(seen)}")

    step("The gateway's settings come from the config server")
    served = http("GET", "http://config-server:8888/gateway/default").json()["propertySources"][0]["source"]
    r = get("/api/products", "bob")
    ok(r.headers["x-ratelimit-burst-capacity"] == str(served["gateway.rate-limit.burst-capacity"]) == "40"
       and r.headers["x-ratelimit-replenish-rate"] == "20",
       "rate limit in the response headers = the values in config-repo/gateway.yml (20/s, burst 40)")

    step("Rate limit per user, kept in Redis")
    with ThreadPoolExecutor(20) as pool:
        statuses = list(pool.map(lambda _: get("/api/products", "bob").status, range(120)))
    note(f"bob sent 120 requests at once: {statuses.count(200)} × 200, {statuses.count(429)} × 429")
    ok(statuses.count(429) > 0 and set(statuses) == {200, 429}, "bob is cut off with 429 after his burst")
    ok(get("/api/products", "alice").status == 200, "alice, at the same moment, is not affected")

    step("pricing-service fails: the page is still served, and the circuit opens")
    faults(PRICING, down=True)
    r = get("/api/products/KB-100")
    show(r)
    ok(r.status == 200 and r.json()["price"]["stale"] and r.json()["degraded"] == ["price-stale"],
       "a product seen before → 200 with its last known price, marked stale")
    r = get("/api/products/SS-1TB")
    ok(r.status == 200 and r.json()["price"] is None and r.json()["degraded"] == ["price"] and r.json()["stock"],
       "a product never priced → 200 without a price, stock still there")
    for _ in range(30):
        get("/api/products/KB-100")
        time.sleep(0.06)
    before = calls(PRICING)
    slowest = 0.0
    for _ in range(20):
        r, took = timed("/api/products/KB-100")
        slowest = max(slowest, took)
        time.sleep(0.06)
    ok(calls(PRICING) == before, "20 more pages, and pricing-service was not called once: both instances' circuits are open")
    ok(slowest < 0.5, f"with the circuit open the page is fast again (slowest {slowest * 1000:.0f} ms)")
    faults(PRICING)
    wait_until(lambda: [get("/api/products/KB-100") for _ in range(4)], lambda rs: all(complete(r) for r in rs), timeout=40, every=1)
    ok(True, "pricing-service is back → after the open period a few trial calls close the circuits; pages are complete again")

    step("pricing-service hangs: the wait is bounded")
    faults(PRICING, latencyMs=5000)
    r, took = timed("/api/products/HS-050")
    ok(r.status == 200 and r.json()["degraded"] == ["price"] and took < 3,
       f"pricing takes 5 s per call; the page came back in {took:.1f} s (3 attempts × 500 ms read timeout) without a price")
    faults(PRICING)
    wait_until(lambda: [get("/api/products/HS-050") for _ in range(4)], lambda rs: all(complete(r) for r in rs), timeout=60, every=1)

    step("inventory-service (gRPC) fails: stock is left out")
    faults(INVENTORY, down=True)
    r = get("/api/products/KB-100")
    show(r)
    ok(r.status == 200 and r.json()["stock"] is None and r.json()["degraded"] == ["stock"] and not r.json()["price"]["stale"],
       "200 with the price and without stock")
    faults(INVENTORY)
    wait_until(lambda: [get("/api/products/KB-100") for _ in range(4)], lambda rs: all(complete(r) for r in rs), timeout=40, every=1)


def one_instance_down() -> None:
    step("One of the two catalog instances is SIGKILLed")
    results = []
    for _ in range(40):
        results.append(get("/api/whoami"))
        time.sleep(0.06)
    hosts = {r.json()["servedBy"] for r in results if r.status == 200}
    ok(all(r.status == 200 for r in results), "40 requests, 40 × 200: a request that hit the dead instance was retried on the other")
    ok(len(hosts) == 1, f"all of them were served by the surviving instance ({hosts.pop()})")


def all_instances_down() -> None:
    step("Both catalog instances are gone, then come back")
    r, took = timed("/api/products/KB-100")
    show(r)
    ok(r.status == 503 and r.json()["code"] == "catalog_unavailable" and r.headers.get("retry-after") == "5",
       "the gateway answers 503 catalog_unavailable with Retry-After, as a problem document")
    slowest = 0.0
    statuses = set()
    for _ in range(30):
        r, took = timed("/api/products/KB-100")
        statuses.add(r.status)
        slowest = max(slowest, took)
        time.sleep(0.06)
    ok(statuses == {503}, "every request gets that answer; none hangs, none sees a stack trace")
    note(f"slowest of the last 30: {slowest * 1000:.0f} ms")
    ok(http("GET", GATEWAY_ADMIN + "/actuator/health/liveness").json()["status"] == "UP", "the gateway itself is healthy")


def instances_back() -> None:
    wait_until(lambda: [get("/api/products/KB-100") for _ in range(6)], lambda rs: all(complete(r) for r in rs), timeout=90, every=1)
    ok(True, "both instances restarted → the gateway's circuit closes by itself, pages are complete again")


def redis_down() -> None:
    step("Redis is stopped")
    results = [get("/api/products/KB-100") for _ in range(10)]
    ok(all(complete(r) for r in results), "requests still pass: without Redis the rate limiter lets them through instead of blocking everyone")
    ok("x-ratelimit-remaining" not in results[-1].headers or results[-1].headers["x-ratelimit-remaining"] == "-1",
       "the response says so: no remaining-tokens count")


def config_refresh() -> None:
    step("A setting changes on the config server; the gateway picks it up without a restart")
    started = http("GET", GATEWAY_ADMIN + "/actuator/metrics/process.start.time").json()["measurements"][0]["value"]
    wait_until(lambda: get("/api/products", "admin"), lambda r: r.status == 200 and r.headers.get("x-ratelimit-burst-capacity") == "40", timeout=30)
    r = http("POST", GATEWAY_ADMIN + "/actuator/refresh")
    note(f"POST /actuator/refresh → changed keys: {r.json()}")
    ok("gateway.rate-limit.burst-capacity" in r.json(), "the gateway fetched the new values")
    r = wait_until(lambda: get("/api/products", "admin"), lambda r: r.headers.get("x-ratelimit-burst-capacity") == "5", timeout=15)
    ok(r.headers["x-ratelimit-replenish-rate"] == "1", "the next response already carries the new limit: 1/s, burst 5")
    again = http("GET", GATEWAY_ADMIN + "/actuator/metrics/process.start.time").json()["measurements"][0]["value"]
    ok(started == again, "same process as before: no restart")
    done("token forwarding, tracing, config, rate limit, three kinds of backend failure, instance loss, Redis loss and a live config change all behaved as described")


if __name__ == "__main__":
    {f.__name__: f for f in (basics, one_instance_down, all_instances_down, instances_back, redis_down, config_refresh)}[sys.argv[1]]()
