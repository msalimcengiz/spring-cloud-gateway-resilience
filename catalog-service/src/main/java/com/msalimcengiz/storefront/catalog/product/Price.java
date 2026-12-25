package com.msalimcengiz.storefront.catalog.product;

import java.math.BigDecimal;

/** {@code stale} is true when pricing-service did not answer and this is the last price it gave. */
public record Price(BigDecimal amount, String currency, boolean stale) {

    public Price asStale() {
        return new Price(amount, currency, true);
    }
}
