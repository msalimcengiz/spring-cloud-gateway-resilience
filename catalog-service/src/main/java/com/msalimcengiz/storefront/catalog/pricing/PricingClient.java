package com.msalimcengiz.storefront.catalog.pricing;

import com.msalimcengiz.storefront.catalog.product.Price;
import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The only way the rest of the service reaches pricing-service. From the outside in:
 *
 * <pre>
 * Retry          up to 3 attempts with backoff; then the fallback
 *  CircuitBreaker  after enough failures, stop calling for a while and fail at once
 *   Bulkhead         at most N calls in flight, so a slow pricing-service cannot take every thread
 *    HTTP call         with connect and read timeouts
 * </pre>
 *
 * (That order is Resilience4j's default for its annotations.) The settings are in application.yml
 * under resilience4j.*.instances.pricing.
 */
@Component
public class PricingClient {

    private final PricingApi api;
    private final LastKnownPrices lastKnown;

    public PricingClient(PricingApi api, LastKnownPrices lastKnown) {
        this.api = api;
        this.lastKnown = lastKnown;
    }

    @Retry(name = "pricing", fallbackMethod = "lastKnownPrice")
    @CircuitBreaker(name = "pricing")
    @Bulkhead(name = "pricing")
    public Optional<Price> price(String sku) {
        var response = api.price(sku);
        var price = new Price(response.amount(), response.currency(), false);
        lastKnown.remember(sku, price);
        return Optional.of(price);
    }

    /**
     * No answer from pricing-service: show the last price it gave, marked as stale, or nothing.
     * Called for every kind of failure: an error, a timeout, an open circuit, a full bulkhead.
     */
    @SuppressWarnings("unused") // called by Resilience4j
    private Optional<Price> lastKnownPrice(String sku, Throwable cause) {
        return lastKnown.find(sku).map(Price::asStale);
    }
}
