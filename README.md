# spring-cloud-gateway-resilience

[![ci](https://github.com/msalimcengiz/spring-cloud-gateway-resilience/actions/workflows/ci.yml/badge.svg)](https://github.com/msalimcengiz/spring-cloud-gateway-resilience/actions/workflows/ci.yml)

An API gateway and the services behind it, built to keep answering while those services fail. **Spring Cloud Gateway** on **Spring Boot 4 / Java 25** in front of a catalog service that needs two others for every page: prices over HTTP and stock over **gRPC**. Any of them can be slow, failing or gone:

- the gateway validates the JWT (Keycloak), rate-limits per user in Redis, balances over the catalog instances it has health-checked, retries a GET on the next instance, and answers with a short 503 when the catalog cannot be reached, within a fixed time
- catalog-service wraps each downstream call in **Resilience4j** (retry, circuit breaker, bulkhead) with timeouts and gRPC deadlines, and serves the page without the part it could not get, saying which part
- settings come from **Spring Cloud Config** and can be changed without a restart
- one request is one trace across all four services (Micrometer Tracing + OpenTelemetry → Jaeger)

The claims are checked by tests, a guided demo, a benchmark and a chaos run that audits every response.

## Try it in 3 minutes

**You need:** Docker with Compose v2, and `make`. Java and Gradle run in containers.

```bash
git clone https://github.com/msalimcengiz/spring-cloud-gateway-resilience && cd spring-cloud-gateway-resilience
make demo    # fresh stack, 11 checked steps (below); the first run builds five images
make test    # 45 tests in five modules; or ./gradlew test with JDK 25
make bench   # virtual threads against platform threads behind a slow service (~13 min)
make chaos   # SIGKILL the services behind the gateway under load, then audit every response
make down
```

`make demo` prints each step and fails if something does not behave as described:

| # | Step | What is checked |
|---|---|---|
| 1 | Token | no token → 401 at the gateway; with a Keycloak token → the full page; catalog-service validated the same token again |
| 2 | Trace | the `X-Trace-Id` of a response is found in Jaeger with spans from all four services |
| 3 | Config server | the rate limit in the response headers is the value in `config-repo/gateway.yml` |
| 4 | Rate limit | one user sends 120 requests at once → 429 after the burst; another user is not affected |
| 5 | pricing-service down | the page is served with the last known price marked stale, or without a price; after enough failures the circuit opens and pricing-service is not called at all; it closes again by itself |
| 6 | pricing-service hangs (5 s) | the page comes back in under 3 s without a price |
| 7 | inventory-service (gRPC) down | the page is served with the price and without stock |
| 8 | One catalog instance SIGKILLed | 40 of 40 requests still answered, all by the other instance |
| 9 | Both catalog instances SIGKILLed | 503 `catalog_unavailable` with `Retry-After`, quickly, every time; the gateway stays healthy; pages return when the instances do |
| 10 | Redis stopped | requests still pass: the rate limiter lets them through instead of blocking everyone |
| 11 | Live config change | a new rate limit on the config server + `POST /actuator/refresh` → the next response carries it; same process, no restart |

After `make up`: gateway http://localhost:8100, traces at http://localhost:16687, sample requests in [requests.http](requests.http).

## The parts

```
client ─► gateway ───────────────► catalog-service ×2 ──HTTP──► pricing-service
           │  JWT check (Keycloak)      │  JWT check again        (prices)
           │  rate limit (Redis)        │  Resilience4j
           │  load balancer + retry     └────────────gRPC──► inventory-service
           │  time limit + circuit                              (stock)
           ▼  breaker → fallback
        config-server (settings for gateway and catalog)      Jaeger (traces from all four)
```

| Module | What it is |
|---|---|
| `gateway` | Spring Cloud Gateway (WebFlux). Routes, filters and limits are configuration; the Java code is security, the circuit breaker settings and the fallback. |
| `catalog-service` | Spring MVC on virtual threads. Builds a product page from its own data, pricing-service and inventory-service. |
| `pricing-service`, `inventory-service` | Deliberately small. They return made-up but stable data and can be told to fail, to be slow or to refuse everything. |
| `inventory-api` | The `.proto` contract and generated gRPC stubs, shared by client and server. |
| `config-server` | Spring Cloud Config Server over plain files (`config-repo/`). |

Built with **Gradle (Kotlin DSL)** as one multi-project build; versions come from the Spring Boot and Spring Cloud BOMs.

### What happens to a request at the gateway

In this order (`gateway/src/main/resources/application.yml`):

| Step | Setting | Why |
|---|---|---|
| JWT | resource server, keys from Keycloak | Nothing unauthenticated reaches a backend. The `Authorization` header is forwarded as it is, and catalog-service validates it again. |
| Rate limit | 20 requests/s per user, burst 40, token bucket in Redis | One user cannot use up the capacity. In Redis, so the limit holds across gateway instances. If Redis is down, requests pass. |
| Circuit breaker + time limit | 4 s for everything below; opens at 50% failures of the last 20 calls, 5 s open | A client waits at most 4 s. When the catalog keeps failing, the gateway stops calling it and answers at once. |
| Bulkhead | 500 calls in flight | A bound on how many requests can pile up on a backend that has stopped answering. |
| Retry | GET only, 2 retries, on connection errors and 5xx | The next attempt goes to another instance. A POST is never repeated. |
| Load balancer | instances that answered their readiness check in the last 2 s, round robin | A dead instance is out of the list within 2 s; until then the retry covers for it. |

There is no service registry. The instance list is configuration, served by the config server: two container names under Compose, one Service name on Kubernetes.

### What happens to a product page in catalog-service

| Call | Protection | When it fails |
|---|---|---|
| pricing-service, HTTP interface client (`@HttpExchange`) | connect timeout 300 ms, read timeout 500 ms; retry (3 attempts, backoff); circuit breaker; bulkhead (50 in flight) | the last price pricing-service gave, marked `stale`, or no price |
| inventory-service, gRPC blocking stub | deadline 400 ms per call; circuit breaker; no retry | no stock |

The page is always a 200, and `degraded` lists what is missing or out of date (`["price-stale"]`, `["price", "stock"]`), so a client never has to guess whether a null means "no data" or "no answer". Last known prices are kept in memory and in Redis, so an instance that was never asked for a product can show the price another instance saw; Redis errors on that path are swallowed.

The time budgets nest: one page costs at most 3 × 500 ms + backoff for the price and 400 ms for the stock, about 2.1 s. That is less than the gateway's 3 s per attempt, which is less than its 4 s in total.

## Benchmark

`make bench`: the same catalog-service image twice, once with `spring.threads.virtual.enabled=true` and once with Tomcat's 200 platform threads, called directly while pricing-service takes 200 ms per call. Three rounds, measured alternately. The bulkhead is lifted for this run, because it would cap both variants at the same number. Run on a MacBook (Apple M4, Docker VM with 4 CPUs) that also runs the load generator and every other container, so the absolute numbers are small; the shape is the point.

| Clients | Threads | Pages/s | p50 ms | p95 ms | p99 ms | Degraded or failed pages |
|---:|---|---:|---:|---:|---:|---:|
| 100 | virtual | 488 (486–490) | 206 | 221 | 233 | 0 of 43306 |
| 100 | platform (200) | 487 (487–488) | 206 | 221 | 235 | 0 of 43274 |
| 400 | virtual | 1978 (1973–1980) | 202 | 213 | 229 | 0 of 176059 |
| 400 | platform (200) | 984 (984–984) | 412 | 485 | 579 | 0 of 88360 |
| 800 | virtual | 3762 (3714–4411) | 206 | 255 | 352 | 54880 of 352796 |
| 800 | platform (200) | 985 (982–986) | 823 | 926 | 972 | 0 of 89406 |
| 1600 | virtual | 7476 (5867–9152) | 85 | 1033 | 1611 | 567898 of 666855 |
| 1600 | platform (200) | 983 (981–990) | 1658 | 1829 | 1863 | 0 of 91539 |

Peak number of platform threads in the JVM over the whole benchmark: 111 with virtual threads, 291 with the platform-thread pool.

What the numbers say:

- **Up to 200 clients there is nothing to see.** Both have a thread for every waiting request.
- **Past 200, platform threads queue.** Throughput stays at about 200 threads ÷ 0.2 s ≈ 1,000 pages/s whatever the number of clients, and the waiting time goes into the response time. Virtual threads keep taking requests: a request that waits for pricing-service holds some heap, not an operating-system thread.
- **The limit moves, it does not disappear.** From 800 clients on, catalog-service on virtual threads sent more than pricing-service could answer on this machine within the 500 ms timeout: calls timed out, the circuit opened and pages were served without a fresh price (the last column; at 1,600 clients that is most pages, which is also why the median there is so low). The platform pool never got there, because 200 threads are also an accidental limit of 200 calls in flight. With virtual threads that limit has to be set on purpose, which is what the bulkhead in normal operation is for.

## Chaos test

`make chaos`: 30 clients ask for product pages through the gateway for 90 s. Every 8 s one of pricing-service, inventory-service or a catalog instance is SIGKILLed and started again; Redis is killed once; both catalog instances are killed together once. The gateway is never touched. k6 classifies every response and recomputes the expected price and stock, so a wrong value would be caught. Last run:

> 90 s of product pages from 30 clients through the gateway while pricing-service, inventory-service and the catalog instances were SIGKILLed 5 times one at a time, both catalog instances once together, and Redis once. 2026-12-25, Darwin arm64.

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

How to read it: a service that is SIGKILLed needs 10 to 15 s to be back (JVM start, readiness), and something is killed every 8 s, so for most of the run at least one part is missing. That is the degraded share. The fallback share is the time both catalog instances were gone. Counted in requests the fallback looks larger than it was, because it answers in a few milliseconds and the clients come straight back; the "seconds" row is the fairer measure.

## How each failure is handled

| Failure | What happens |
|---|---|
| No token, bad token | 401 at the gateway; no backend is called |
| A user sends too much | 429 for that user, with `X-RateLimit-*` headers; others unaffected |
| Redis down | the rate limiter lets requests through; last known prices fall back to each instance's memory |
| pricing-service returns errors | retried up to 3 times; then stale price or no price |
| pricing-service hangs | each attempt is cut at 500 ms |
| pricing-service keeps failing | circuit opens; pages are fast again and it is left alone; trial calls after 5 s |
| Too many calls waiting on pricing-service | bulkhead refuses the rest at once; they get the fallback instead of a thread |
| inventory-service down or slow | deadline, then circuit; page without stock |
| One catalog instance dies | retry on the other instance; out of the load balancer's list within 2 s |
| All catalog instances die, or catalog hangs | 503 `catalog_unavailable` + `Retry-After` within 4 s, then at once while the circuit is open |
| Config server down | running services keep their settings; a service that starts without it fails to start, on purpose |
| A setting has to change | edit on the config server, `POST /actuator/refresh` (management port, not published) |

### Bugs the tests, the demo and the chaos run caught

- **A bulkhead nobody configured opened the circuit on a healthy backend.** The first chaos run started with five seconds of fallback before anything had been killed. Spring Cloud CircuitBreaker puts a semaphore bulkhead inside every circuit breaker, with Resilience4j's default of 25 calls in flight. Thirty clients on a cold JVM were enough: refused calls counted as failures, ten failures opened the circuit. The limit is now set on purpose (500), a refusal is no longer a backend failure, and the fallback logs its cause, which is how this was found.
- **One dead instance of two still cost requests.** The demo's sequential requests were all rescued by the retry. Under 30 concurrent clients, round robin could hand the same request the dead instance three times in a row (one request in eight, by the arithmetic); in a 60 s chaos run about 200 requests reached the fallback because of one dead instance while the other was fine. The load balancer now health-checks the instances. That needed one more thing: its health-check mode wants a `WebClient.Builder` bean, which Spring Boot 4 only provides with `spring-boot-starter-webclient`; without it the load balancer had no instances at all, with nothing in the log but "No servers available".
- **"Last known price" was known to one instance only.** The demo asked for a product, took pricing-service down and expected a stale price; half the time the request landed on the instance that had never seen that product. The prices are now also in Redis, written only when they change, and the test for it pauses Redis to check that the failure path cannot fail.
- **A cold service tripped its own circuit breakers.** The first calls over a new gRPC channel ran into the 400 ms deadline under load, and ten of them opened the circuit on a healthy inventory-service. catalog-service now makes 20 warm-up calls to both backends before it reports ready, bypassing the breakers.
- **The timeouts did not add up.** With an 800 ms read timeout and three attempts, a page could take 2.6 s while the gateway gave an attempt 2 s: the gateway would have abandoned a request that was about to succeed and sent it again. See the budget above.
- **The fault endpoint rejected `{"down": true}`.** Jackson 3 refuses a missing primitive record component by default; the settings record now uses boxed types with defaults.

### Known limits

- No service registry. The instance list is configuration plus health checks, which is enough for a fixed set of instances and for Kubernetes Services, not for instances that come and go by themselves.
- The gateway forwards the caller's token. It is a resource server, not an OAuth2 client; the `TokenRelay` filter (for a gateway that logs users in itself) is not used.
- The time limiter is at the gateway. Inside catalog-service the limits are the HTTP read timeout and the gRPC deadline, not Resilience4j's `TimeLimiter`.
- Traces go to Jaeger's all-in-one image. Metrics are exposed for Prometheus on every service but nothing scrapes them here.
- pricing-service and inventory-service have no authentication of their own; under Compose they are simply not published, on Kubernetes `deploy/k8s/network-policy.yaml` limits who may call them. No mTLS.
- The products are a fixed list in memory. This project is about the calls, not about storage.
- Benchmark and chaos numbers are from one laptop; the Kubernetes manifests are validated against the schema, not applied to a cluster.

## Tests

| Module | |
|---|---|
| `gateway` (13) | The gateway on a real port, two WireMock catalog instances, Redis in Testcontainers: 401s, token forwarding and prefix stripping, round robin, health-checked instance list, retry on the next instance, no retry for POST, fallback, time limit, circuit opening, bulkhead not opening the circuit, 404 passed through, rate limit per user |
| `catalog-service` (23) | The service against a WireMock pricing-service and a real gRPC server: full page, retry counts, stale price, read timeout, circuit opening for both backends, bulkhead under concurrency, gRPC deadline, security; last known prices shared through a real Redis and with Redis paused; unit tests for the page logic and role mapping |
| `config-server` (3) | serves the repository's files; the overrides directory wins |
| `pricing-service` (3), `inventory-service` (3) | the made-up data is stable; fault injection works; gRPC status codes |

## Run it

```bash
make up                 # gateway :8100, Keycloak :8101 (alice / alice-demo-only), Jaeger UI :16687
make k8s-validate       # render deploy/k8s with kustomize and validate it
./gradlew :gateway:test # one module
```

Every password in `docker-compose.yml` and the Keycloak realm is a throwaway demo value. The gateway's health, metrics and refresh endpoints are on a separate management port that Compose does not publish.

## Layout

```
gateway/              routes and filters (application.yml), security, circuit breaker and bulkhead settings, fallback
catalog-service/      product page, PricingClient (HTTP + Resilience4j), InventoryClient (gRPC), last known prices, warm-up
pricing-service/      prices over HTTP, fault injection
inventory-service/    stock over gRPC, fault injection
inventory-api/        inventory.proto and the generated stubs
config-server/        Spring Cloud Config Server
config-repo/          the settings it serves
bench/ chaos/ demo/   k6 scripts and the scripts behind make bench / chaos / demo
deploy/               Keycloak realm, Kubernetes manifests (deployments, services, HPAs, PDBs, network policies)
```

Stack: Java 25 (virtual threads, records), Spring Boot 4.2, Spring Cloud 2026.0 (Gateway, Config, CircuitBreaker, LoadBalancer), Resilience4j 2.4, Spring Security OAuth2 resource server + Keycloak, gRPC + Protocol Buffers (Spring gRPC), HTTP interface clients on RestClient, Redis, Micrometer Tracing + OpenTelemetry + Jaeger, Gradle (Kotlin DSL), JUnit 5, Mockito, WireMock, Testcontainers, k6, Docker, GitHub Actions, Kubernetes manifests.

## License

MIT
