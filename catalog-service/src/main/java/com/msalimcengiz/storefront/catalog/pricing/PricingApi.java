package com.msalimcengiz.storefront.catalog.pricing;

import java.math.BigDecimal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/** pricing-service as a Java interface; Spring generates the HTTP client behind it. */
@HttpExchange("/prices")
public interface PricingApi {

    record PriceResponse(String sku, BigDecimal amount, String currency) {}

    @GetExchange("/{sku}")
    PriceResponse price(@PathVariable String sku);
}
