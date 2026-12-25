package com.msalimcengiz.storefront.pricing;

import java.math.BigDecimal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PriceController {

    record PriceResponse(String sku, BigDecimal amount, String currency) {}

    private final Faults faults;

    PriceController(Faults faults) {
        this.faults = faults;
    }

    @GetMapping("/prices/{sku}")
    ResponseEntity<PriceResponse> price(@PathVariable String sku) {
        if (faults.shouldFail()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        return ResponseEntity.ok(new PriceResponse(sku, priceOf(sku), "TRY"));
    }

    /** A stable made-up price per SKU: 10.00 to 509.99. */
    static BigDecimal priceOf(String sku) {
        return BigDecimal.valueOf(1000 + Math.floorMod(sku.hashCode(), 50_000), 2);
    }
}
