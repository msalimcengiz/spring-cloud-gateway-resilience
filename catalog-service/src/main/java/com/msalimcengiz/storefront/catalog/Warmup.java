package com.msalimcengiz.storefront.catalog;

import com.msalimcengiz.storefront.catalog.pricing.PricingApi;
import com.msalimcengiz.storefront.inventory.v1.InventoryGrpc;
import com.msalimcengiz.storefront.inventory.v1.StockRequest;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Makes a few calls to both backends before the service reports itself ready.
 *
 * <p>The first call over a new gRPC channel or HTTP client takes several times longer than the
 * hundredth: connections are opened, classes loaded, nothing is compiled yet. Under load, those
 * first slow calls can run into the deadline, and enough of them open the circuit on a perfectly
 * healthy backend. Runners finish before readiness turns to "accepting traffic", so the cost is
 * paid here. The calls bypass the circuit breakers on purpose: a backend that is down at startup
 * must not be held against it later.
 */
@Component
@ConditionalOnProperty(name = "catalog.warmup", havingValue = "true", matchIfMissing = true)
class Warmup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(Warmup.class);
    private static final int ROUNDS = 20;

    private final PricingApi pricing;
    private final InventoryGrpc.InventoryBlockingStub inventory;

    Warmup(PricingApi pricing, InventoryGrpc.InventoryBlockingStub inventory) {
        this.pricing = pricing;
        this.inventory = inventory;
    }

    @Override
    public void run(ApplicationArguments args) {
        long start = System.nanoTime();
        int failures = 0;
        for (int i = 0; i < ROUNDS && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5); i++) {
            try {
                pricing.price("KB-100");
                inventory.withDeadlineAfter(2, TimeUnit.SECONDS).getStock(StockRequest.newBuilder().setSku("KB-100").build());
            } catch (RuntimeException e) {
                failures++;
            }
        }
        log.info("Warm-up finished in {} ms ({} of {} rounds failed)", (System.nanoTime() - start) / 1_000_000, failures, ROUNDS);
    }
}
