package com.msalimcengiz.storefront.catalog.inventory;

import com.msalimcengiz.storefront.catalog.CatalogProperties;
import com.msalimcengiz.storefront.catalog.product.Stock;
import com.msalimcengiz.storefront.inventory.v1.InventoryGrpc;
import com.msalimcengiz.storefront.inventory.v1.StockRequest;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * inventory-service over gRPC. Every call has a deadline, which the server sees too and can stop
 * working when it passes. No retry here: stock is shown as "unknown" rather than making the
 * page wait longer. The circuit breaker stops the calls when the service keeps failing.
 */
@Component
public class InventoryClient {

    private final InventoryGrpc.InventoryBlockingStub stub;
    private final Duration deadline;

    public InventoryClient(InventoryGrpc.InventoryBlockingStub stub, CatalogProperties properties) {
        this.stub = stub;
        this.deadline = properties.inventory().deadline();
    }

    @CircuitBreaker(name = "inventory", fallbackMethod = "unknown")
    public Optional<Stock> stock(String sku) {
        var reply = stub.withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                .getStock(StockRequest.newBuilder().setSku(sku).build());
        return Optional.of(new Stock(reply.getAvailable(), reply.getWarehouse()));
    }

    @SuppressWarnings("unused") // called by Resilience4j
    private Optional<Stock> unknown(String sku, Throwable cause) {
        return Optional.empty();
    }
}
