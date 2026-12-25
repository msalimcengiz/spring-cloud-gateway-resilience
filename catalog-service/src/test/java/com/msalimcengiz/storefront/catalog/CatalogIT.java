package com.msalimcengiz.storefront.catalog;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import com.github.tomakehurst.wiremock.client.WireMock;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.msalimcengiz.storefront.catalog.pricing.LastKnownPrices;
import com.msalimcengiz.storefront.inventory.v1.InventoryGrpc;
import com.msalimcengiz.storefront.inventory.v1.StockReply;
import com.msalimcengiz.storefront.inventory.v1.StockRequest;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The whole service against a fake pricing-service (WireMock, real HTTP) and a fake
 * inventory-service (a real gRPC server on a local port). Requests go through the real security
 * filter chain and the real Resilience4j aspects; only the JWT itself is supplied by the test.
 */
@SpringBootTest(properties = {
        "spring.cloud.config.enabled=false",
        "catalog.warmup=false",
        "catalog.pricing.read-timeout=250ms",
        "catalog.inventory.deadline=250ms",
        "resilience4j.retry.instances.pricing.wait-duration=10ms",
        "resilience4j.bulkhead.instances.pricing.max-concurrent-calls=2",
})
@AutoConfigureMockMvc
class CatalogIT {

    static final WireMockServer pricing = new WireMockServer(options().dynamicPort());
    static final FakeInventory inventory = new FakeInventory();
    static Server inventoryServer;

    @Autowired MockMvc mvc;
    @Autowired CircuitBreakerRegistry breakers;
    @Autowired LastKnownPrices lastKnownPrices;

    @BeforeAll
    static void startBackends() throws Exception {
        pricing.start();
        inventoryServer = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create()).addService(inventory).build().start();
    }

    @AfterAll
    static void stopBackends() {
        pricing.stop();
        inventoryServer.shutdownNow();
    }

    @DynamicPropertySource
    static void backends(DynamicPropertyRegistry registry) {
        registry.add("catalog.pricing.base-url", pricing::baseUrl);
        registry.add("spring.grpc.client.channel.inventory.target", () -> "static://localhost:" + inventoryServer.getPort());
    }

    @BeforeEach
    void reset() {
        pricing.resetAll();
        pricing.stubFor(WireMock.get(urlPathMatching("/prices/.*")).willReturn(okJson("{\"sku\":\"x\",\"amount\":129.90,\"currency\":\"TRY\"}")));
        inventory.reset();
        breakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
        lastKnownPrices.forgetLocal();
    }

    private MvcResult view(String sku) throws Exception {
        return mvc.perform(get("/products/" + sku).with(jwt())).andReturn();
    }

    @Test
    void a_product_page_combines_the_product_its_price_over_http_and_its_stock_over_grpc() throws Exception {
        mvc.perform(get("/products/KB-100").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Mechanical keyboard"))
                .andExpect(jsonPath("$.price.amount").value(129.90))
                .andExpect(jsonPath("$.price.stale").value(false))
                .andExpect(jsonPath("$.stock.available").value(7))
                .andExpect(jsonPath("$.stock.warehouse").value("IST-1"))
                .andExpect(jsonPath("$.degraded").isEmpty());
    }

    @Test
    void a_failing_pricing_service_is_tried_three_times_then_the_page_is_served_without_a_price() throws Exception {
        pricing.stubFor(WireMock.get(urlPathMatching("/prices/.*")).willReturn(aResponse().withStatus(503)));

        mvc.perform(get("/products/KB-100").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").doesNotExist())
                .andExpect(jsonPath("$.stock.available").value(7))
                .andExpect(jsonPath("$.degraded[0]").value("price"));

        pricing.verify(3, getRequestedFor(urlPathMatching("/prices/KB-100")));
    }

    @Test
    void one_failure_is_hidden_by_the_retry() throws Exception {
        pricing.stubFor(WireMock.get(urlPathMatching("/prices/.*")).inScenario("flaky").whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(503)).willSetStateTo("recovered"));
        pricing.stubFor(WireMock.get(urlPathMatching("/prices/.*")).inScenario("flaky").whenScenarioStateIs("recovered")
                .willReturn(okJson("{\"sku\":\"x\",\"amount\":129.90,\"currency\":\"TRY\"}")));

        mvc.perform(get("/products/KB-100").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price.amount").value(129.90))
                .andExpect(jsonPath("$.degraded").isEmpty());

        pricing.verify(2, getRequestedFor(urlPathMatching("/prices/KB-100")));
    }

    @Test
    void when_pricing_fails_after_it_answered_once_the_last_price_is_shown_as_stale() throws Exception {
        view("KB-100");
        pricing.stubFor(WireMock.get(urlPathMatching("/prices/.*")).willReturn(aResponse().withStatus(503)));

        mvc.perform(get("/products/KB-100").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price.amount").value(129.90))
                .andExpect(jsonPath("$.price.stale").value(true))
                .andExpect(jsonPath("$.degraded[0]").value("price-stale"));
    }

    @Test
    void a_hanging_pricing_service_costs_the_read_timeout_not_its_own_delay() throws Exception {
        pricing.stubFor(WireMock.get(urlPathMatching("/prices/.*")).willReturn(okJson("{}").withFixedDelay(5_000)));

        long start = System.nanoTime();
        mvc.perform(get("/products/KB-100").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.degraded[0]").value("price"));
        long tookMs = (System.nanoTime() - start) / 1_000_000;

        // three attempts of 250 ms plus backoff, far from the 5 s the service would have taken
        assertThat(tookMs).isLessThan(2_000);
    }

    @Test
    void after_enough_failures_the_circuit_opens_and_pricing_is_not_called_any_more() throws Exception {
        pricing.stubFor(WireMock.get(urlPathMatching("/prices/.*")).willReturn(aResponse().withStatus(503)));

        for (int i = 0; i < 4; i++) { // 4 pages × 3 attempts = 12 failed calls ≥ minimum-number-of-calls (10)
            view("KB-100");
        }
        assertThat(breakers.circuitBreaker("pricing").getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int before = pricing.countRequestsMatching(getRequestedFor(urlPathMatching("/prices/.*")).build()).getCount();

        for (int i = 0; i < 5; i++) {
            mvc.perform(get("/products/KB-100").with(jwt())).andExpect(status().isOk()).andExpect(jsonPath("$.degraded[0]").value("price"));
        }

        int after = pricing.countRequestsMatching(getRequestedFor(urlPathMatching("/prices/.*")).build()).getCount();
        assertThat(after).isEqualTo(before);
    }

    @Test
    void the_bulkhead_lets_only_two_calls_wait_for_a_slow_pricing_service() throws Exception {
        pricing.stubFor(WireMock.get(urlPathMatching("/prices/.*"))
                .willReturn(okJson("{\"sku\":\"x\",\"amount\":129.90,\"currency\":\"TRY\"}").withFixedDelay(150)));
        int callers = 8;
        var start = new CountDownLatch(1);
        List<Callable<String>> calls = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            calls.add(() -> {
                start.await();
                return view("KB-100").getResponse().getContentAsString();
            });
        }

        List<String> bodies = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(callers)) {
            var futures = calls.stream().map(pool::submit).toList();
            start.countDown();
            for (var future : futures) {
                bodies.add(future.get());
            }
        }

        long withPrice = bodies.stream().filter(b -> b.contains("\"degraded\":[]")).count();
        assertThat(withPrice).isBetween(1L, 2L);
        assertThat(pricing.countRequestsMatching(getRequestedFor(urlPathMatching("/prices/.*")).build()).getCount()).isLessThanOrEqualTo(2);
    }

    @Test
    void an_unavailable_inventory_service_leaves_the_stock_out_and_keeps_the_price() throws Exception {
        inventory.failWith = Status.UNAVAILABLE;

        mvc.perform(get("/products/KB-100").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price.amount").value(129.90))
                .andExpect(jsonPath("$.stock").doesNotExist())
                .andExpect(jsonPath("$.degraded[0]").value("stock"));
    }

    @Test
    void a_slow_inventory_service_is_cut_off_at_the_deadline() throws Exception {
        inventory.delayMs = 3_000;

        long start = System.nanoTime();
        mvc.perform(get("/products/KB-100").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.degraded[0]").value("stock"));

        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(1_500);
    }

    @Test
    void the_inventory_circuit_opens_too() throws Exception {
        inventory.failWith = Status.UNAVAILABLE;

        for (int i = 0; i < 10; i++) {
            view("KB-100");
        }
        assertThat(breakers.circuitBreaker("inventory").getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int before = inventory.calls.get();

        view("KB-100");

        assertThat(inventory.calls.get()).isEqualTo(before);
    }

    @Test
    void without_a_token_nothing_is_served() throws Exception {
        mvc.perform(get("/products")).andExpect(status().isUnauthorized());
        mvc.perform(get("/products/KB-100")).andExpect(status().isUnauthorized());
        assertThat(inventory.calls.get()).isZero();
    }

    @Test
    void whoami_shows_the_user_and_roles_from_the_token() throws Exception {
        mvc.perform(get("/whoami").with(jwt().jwt(j -> j.subject("u-1").claim("preferred_username", "alice"))
                        .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user").value("alice"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_CUSTOMER"));
    }

    @Test
    void an_unknown_sku_is_a_404_problem_and_the_list_has_twelve_products() throws Exception {
        mvc.perform(get("/products/NOPE").with(jwt()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("product_not_found"));
        mvc.perform(get("/products").with(jwt())).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(12));
    }

    static final class FakeInventory extends InventoryGrpc.InventoryImplBase {
        final AtomicInteger calls = new AtomicInteger();
        volatile Status failWith;
        volatile long delayMs;

        void reset() {
            calls.set(0);
            failWith = null;
            delayMs = 0;
        }

        @Override
        public void getStock(StockRequest request, StreamObserver<StockReply> observer) {
            calls.incrementAndGet();
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (failWith != null) {
                observer.onError(failWith.asRuntimeException());
                return;
            }
            observer.onNext(StockReply.newBuilder().setSku(request.getSku()).setAvailable(7).setWarehouse("IST-1").build());
            observer.onCompleted();
        }
    }
}
