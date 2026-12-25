package com.msalimcengiz.storefront.catalog;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the two downstream services are, and how long a call to each may take. */
@ConfigurationProperties("catalog")
public record CatalogProperties(Pricing pricing, Inventory inventory) {

    /** {@code sharedLastKnownPrices}: also keep the last known prices in Redis, for the other instances. */
    public record Pricing(String baseUrl, Duration connectTimeout, Duration readTimeout, boolean sharedLastKnownPrices) {}

    /** The channel itself is configured under spring.grpc.client; this is the deadline per call. */
    public record Inventory(Duration deadline) {}
}
