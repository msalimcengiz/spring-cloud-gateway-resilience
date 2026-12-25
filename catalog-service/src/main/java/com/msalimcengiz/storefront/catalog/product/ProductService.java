package com.msalimcengiz.storefront.catalog.product;

import com.msalimcengiz.storefront.catalog.inventory.InventoryClient;
import com.msalimcengiz.storefront.catalog.pricing.PricingClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Builds the product page from three sources. The product itself is ours; price and stock belong
 * to other services, and each of them may be slow or gone. Neither is allowed to take the page
 * down: a missing part is left out and named in {@code degraded}.
 */
@Service
public class ProductService {

    private final ProductCatalog catalog;
    private final PricingClient pricing;
    private final InventoryClient inventory;

    public ProductService(ProductCatalog catalog, PricingClient pricing, InventoryClient inventory) {
        this.catalog = catalog;
        this.pricing = pricing;
        this.inventory = inventory;
    }

    public List<Product> list() {
        return catalog.all();
    }

    public Optional<ProductView> view(String sku) {
        return catalog.find(sku).map(product -> {
            Optional<Price> price = pricing.price(sku);
            Optional<Stock> stock = inventory.stock(sku);

            List<String> degraded = new ArrayList<>();
            if (price.isEmpty()) {
                degraded.add("price");
            } else if (price.get().stale()) {
                degraded.add("price-stale");
            }
            if (stock.isEmpty()) {
                degraded.add("stock");
            }
            return new ProductView(product.sku(), product.name(), product.category(),
                    price.orElse(null), stock.orElse(null), List.copyOf(degraded));
        });
    }
}
