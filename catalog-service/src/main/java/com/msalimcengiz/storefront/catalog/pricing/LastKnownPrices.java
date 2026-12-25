package com.msalimcengiz.storefront.catalog.pricing;

import com.msalimcengiz.storefront.catalog.CatalogProperties;
import com.msalimcengiz.storefront.catalog.product.Price;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * The last price pricing-service gave for each product: what the page shows, marked stale, when
 * pricing-service does not answer.
 *
 * <p>Kept in this instance's memory and, when enabled, in Redis, so that an instance which has
 * never been asked for a product can still show the price another instance saw. Redis is
 * best-effort here: this class is used on the failure path, and a second failure must not make
 * things worse. Every Redis error is swallowed and the answer is then simply "no price known".
 */
@Component
public class LastKnownPrices {

    private static final Logger log = LoggerFactory.getLogger(LastKnownPrices.class);
    private static final String KEY = "catalog:last-price:";
    private static final Duration KEEP = Duration.ofHours(24);

    private final Map<String, Price> local = new ConcurrentHashMap<>();
    private final StringRedisTemplate redis; // null when the shared cache is off

    public LastKnownPrices(CatalogProperties properties, ObjectProvider<StringRedisTemplate> redis) {
        this.redis = properties.pricing().sharedLastKnownPrices() ? redis.getIfAvailable() : null;
    }

    /** Called after every successful price call. Writes to Redis only when the price is new or has changed. */
    public void remember(String sku, Price price) {
        Price previous = local.put(sku, price);
        if (redis == null || price.equals(previous)) {
            return;
        }
        try {
            redis.opsForValue().set(KEY + sku, price.amount().toPlainString() + " " + price.currency(), KEEP);
        } catch (RuntimeException e) {
            local.remove(sku, price); // so the next call tries the write again
            log.debug("Could not store the last known price of {} in Redis: {}", sku, e.toString());
        }
    }

    public Optional<Price> find(String sku) {
        Price known = local.get(sku);
        if (known != null || redis == null) {
            return Optional.ofNullable(known);
        }
        try {
            String stored = redis.opsForValue().get(KEY + sku);
            if (stored == null) {
                return Optional.empty();
            }
            String[] parts = stored.split(" ");
            return Optional.of(new Price(new BigDecimal(parts[0]), parts[1], false));
        } catch (RuntimeException e) {
            log.debug("Could not read the last known price of {} from Redis: {}", sku, e.toString());
            return Optional.empty();
        }
    }

    /** For tests: forgets what this instance has in memory (not what is in Redis). */
    public void forgetLocal() {
        local.clear();
    }
}
