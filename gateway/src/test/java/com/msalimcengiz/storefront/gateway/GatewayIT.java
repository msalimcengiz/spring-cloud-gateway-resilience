package com.msalimcengiz.storefront.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import reactor.core.publisher.Mono;

/**
 * The gateway on a real port, in front of two fake catalog instances (WireMock) and a real Redis
 * (Testcontainers). Only the JWT signature check is replaced: a token "alice" is user alice,
 * the token "forged" is rejected.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.cloud.config.enabled=false",
        "management.server.port=0",
        "gateway.rate-limit.replenish-rate=5",
        "gateway.rate-limit.burst-capacity=10",
        "gateway.resilience.timeout=600ms",
        "gateway.resilience.wait-in-open-state=60s",
        "gateway.resilience.max-concurrent-calls=4",
        "spring.cloud.loadbalancer.health-check.interval=300ms",
})
class GatewayIT {

    // Fixed ports, so an instance that a test stops comes back at the address the gateway knows.
    static final WireMockServer catalogA = new WireMockServer(options().port(freePort()));
    static final WireMockServer catalogB = new WireMockServer(options().port(freePort()));
    @SuppressWarnings("resource")
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @LocalServerPort int port;
    @Autowired CircuitBreakerRegistry breakers;
    WebTestClient client;
    String user;

    @TestConfiguration
    static class TestTokens {
        @Bean
        ReactiveJwtDecoder jwtDecoder() {
            return token -> "forged".equals(token)
                    ? Mono.error(new BadJwtException("bad signature"))
                    : Mono.just(Jwt.withTokenValue(token).header("alg", "none").subject("id-" + token)
                            .claim("preferred_username", token).build());
        }
    }

    @BeforeAll
    static void startBackends() {
        catalogA.start();
        catalogB.start();
        redis.start();
    }

    @AfterAll
    static void stopBackends() {
        catalogA.stop();
        catalogB.stop();
        redis.stop();
    }

    @DynamicPropertySource
    static void backends(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.discovery.client.simple.instances.catalog[0].uri", catalogA::baseUrl);
        registry.add("spring.cloud.discovery.client.simple.instances.catalog[1].uri", catalogB::baseUrl);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @BeforeEach
    void reset() throws InterruptedException {
        for (var catalog : List.of(catalogA, catalogB)) {
            if (!catalog.isRunning()) {
                catalog.start();
            }
            catalog.resetAll();
            // The load balancer's health check. Priority 1, so a test that makes "everything" fail
            // still leaves the instance in the list: those tests are about failing requests.
            catalog.stubFor(WireMock.get(urlPathMatching("/actuator/health/.*")).atPriority(1).willReturn(okJson("{\"status\":\"UP\"}")));
            catalog.stubFor(any(anyUrl()).willReturn(okJson("{\"ok\":true}")));
        }
        Thread.sleep(1_000); // three health-check rounds, so both instances are in the list again
        breakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
        client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).responseTimeout(Duration.ofSeconds(10)).build();
        user = "user-" + UUID.randomUUID(); // a fresh rate-limit bucket for every test
    }

    private static int freePort() {
        try (var socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private WebTestClient.ResponseSpec get(String path, String token) {
        return client.get().uri(path).headers(h -> h.setBearerAuth(token)).exchange();
    }

    private static int received(WireMockServer server) {
        // without the load balancer's health checks
        return server.countRequestsMatching(anyRequestedFor(urlPathMatching("/(products|orders).*")).build()).getCount();
    }

    @Test
    void without_a_token_the_request_stops_at_the_gateway() {
        client.get().uri("/api/products").exchange().expectStatus().isUnauthorized();
        get("/api/products", "forged").expectStatus().isUnauthorized();

        assertThat(received(catalogA) + received(catalogB)).isZero();
    }

    @Test
    void a_request_with_a_token_reaches_the_backend_without_the_api_prefix_and_with_the_token() {
        get("/api/products/KB-100", user).expectStatus().isOk().expectBody().jsonPath("$.ok").isEqualTo(true);

        var request = getRequestedFor(urlEqualTo("/products/KB-100")).withHeader("Authorization", equalTo("Bearer " + user));
        assertThat(catalogA.countRequestsMatching(request.build()).getCount()
                + catalogB.countRequestsMatching(request.build()).getCount()).isEqualTo(1);
    }

    @Test
    void requests_are_spread_over_both_instances() {
        for (int i = 0; i < 8; i++) {
            get("/api/products", user).expectStatus().isOk();
        }

        assertThat(received(catalogA) + received(catalogB)).isEqualTo(8);
        assertThat(received(catalogA)).isBetween(3, 5); // round robin; the list is rebuilt by every health-check round
    }

    @Test
    void when_one_instance_is_gone_every_get_is_still_answered_by_the_other() {
        catalogB.stop();

        for (int i = 0; i < 8; i++) {
            get("/api/products", user).expectStatus().isOk();
        }

        assertThat(received(catalogA)).isEqualTo(8);
    }

    @Test
    void an_instance_that_stops_answering_its_health_check_gets_no_more_requests() throws Exception {
        catalogB.stubFor(WireMock.get(urlPathMatching("/actuator/health/.*")).atPriority(1).willReturn(aResponse().withStatus(503)));
        Thread.sleep(1_000);

        for (int i = 0; i < 8; i++) {
            get("/api/products", user).expectStatus().isOk();
        }

        assertThat(received(catalogA)).isEqualTo(8);
        assertThat(received(catalogB)).isZero();
    }

    @Test
    void a_failing_instance_is_hidden_by_the_retry_on_the_next_one() {
        catalogB.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500)));

        for (int i = 0; i < 8; i++) {
            get("/api/products", user).expectStatus().isOk();
        }
    }

    @Test
    void a_post_is_never_sent_twice() {
        catalogA.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500)));
        catalogB.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500)));

        client.post().uri("/api/orders").headers(h -> h.setBearerAuth(user)).bodyValue("{}").exchange()
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(received(catalogA) + received(catalogB)).isEqualTo(1);
    }

    @Test
    void when_every_instance_fails_the_client_gets_the_fallback() {
        catalogA.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500)));
        catalogB.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500)));

        get("/api/products", user)
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectHeader().valueEquals("Retry-After", "5")
                .expectHeader().contentTypeCompatibleWith("application/problem+json")
                .expectBody().jsonPath("$.code").isEqualTo("catalog_unavailable");

        assertThat(received(catalogA) + received(catalogB)).isEqualTo(3); // the first try and two retries
    }

    @Test
    void a_backend_that_hangs_is_cut_off_by_the_time_limit() {
        catalogA.stubFor(any(anyUrl()).willReturn(okJson("{}").withFixedDelay(5_000)));
        catalogB.stubFor(any(anyUrl()).willReturn(okJson("{}").withFixedDelay(5_000)));

        long start = System.nanoTime();
        get("/api/products", user)
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectBody().jsonPath("$.code").isEqualTo("catalog_unavailable");

        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(2_000);
    }

    @Test
    void after_enough_failures_the_circuit_opens_and_the_backend_is_left_alone() {
        catalogA.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500)));
        catalogB.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500)));
        List<String> users = new ArrayList<>();
        for (int i = 0; i < 10; i++) { // minimum-number-of-calls; one user each, so the rate limit stays out of it
            users.add("user-" + UUID.randomUUID());
            get("/api/products", users.get(i)).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }
        assertThat(breakers.circuitBreaker("catalog").getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int before = received(catalogA) + received(catalogB);

        for (int i = 0; i < 5; i++) {
            get("/api/products", user)
                    .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                    .expectBody().jsonPath("$.code").isEqualTo("catalog_unavailable");
        }

        assertThat(received(catalogA) + received(catalogB)).isEqualTo(before);
    }

    @Test
    void more_calls_in_flight_than_the_bulkhead_allows_get_the_fallback_and_do_not_open_the_circuit() throws Exception {
        catalogA.stubFor(any(anyUrl()).willReturn(okJson("{}").withFixedDelay(300)));
        catalogB.stubFor(any(anyUrl()).willReturn(okJson("{}").withFixedDelay(300)));
        int callers = 16;
        var start = new java.util.concurrent.CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(callers)) {
            List<java.util.concurrent.Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                String caller = "user-" + UUID.randomUUID();
                futures.add(pool.submit(() -> {
                    start.await();
                    return get("/api/products", caller).returnResult(String.class).getStatus().value();
                }));
            }
            start.countDown();
            for (var future : futures) {
                statuses.add(future.get());
            }
        }

        assertThat(statuses).containsOnly(200, 503);
        assertThat(statuses.stream().filter(s -> s == 200).count()).isBetween(1L, 4L);
        assertThat(received(catalogA) + received(catalogB)).isLessThanOrEqualTo(4);
        assertThat(breakers.circuitBreaker("catalog").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void a_404_from_the_backend_is_passed_on_and_is_not_a_failure() {
        catalogA.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(404).withBody("{\"code\":\"product_not_found\"}")));
        catalogB.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(404).withBody("{\"code\":\"product_not_found\"}")));

        for (int i = 0; i < 12; i++) {
            get("/api/products/NOPE", "user-" + UUID.randomUUID()).expectStatus().isNotFound()
                    .expectBody().jsonPath("$.code").isEqualTo("product_not_found");
        }

        assertThat(breakers.circuitBreaker("catalog").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(received(catalogA) + received(catalogB)).isEqualTo(12);
    }

    @Test
    void a_user_who_sends_too_much_gets_429_and_other_users_are_not_affected() {
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            statuses.add(get("/api/products", user).returnResult(String.class).getStatus().value());
        }

        // burst capacity 10, refilled at 5/s while the loop runs
        assertThat(statuses.subList(0, 10)).containsOnly(200);
        assertThat(statuses).contains(429);
        assertThat(received(catalogA) + received(catalogB)).isEqualTo((int) statuses.stream().filter(s -> s == 200).count());

        get("/api/products", "someone-else-" + UUID.randomUUID())
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-RateLimit-Burst-Capacity", "10")
                .expectHeader().valueEquals("X-RateLimit-Remaining", "9");
    }
}
