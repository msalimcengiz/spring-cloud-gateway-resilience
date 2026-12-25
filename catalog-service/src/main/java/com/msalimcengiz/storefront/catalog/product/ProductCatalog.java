package com.msalimcengiz.storefront.catalog.product;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The products themselves. Fixed data: this project is about the calls around it, not about storage. */
@Component
public class ProductCatalog {

    private static final List<Product> PRODUCTS = List.of(
            new Product("KB-100", "Mechanical keyboard", "peripherals"),
            new Product("MS-200", "Wireless mouse", "peripherals"),
            new Product("MN-270", "27\" monitor", "displays"),
            new Product("MN-340", "34\" ultrawide monitor", "displays"),
            new Product("HS-050", "Headset", "audio"),
            new Product("SP-020", "Desktop speakers", "audio"),
            new Product("WC-108", "1080p webcam", "video"),
            new Product("DK-001", "USB-C dock", "accessories"),
            new Product("CB-003", "USB-C cable 2 m", "accessories"),
            new Product("ST-001", "Laptop stand", "accessories"),
            new Product("SS-512", "512 GB SSD", "storage"),
            new Product("SS-1TB", "1 TB SSD", "storage"));

    public List<Product> all() {
        return PRODUCTS;
    }

    public Optional<Product> find(String sku) {
        return PRODUCTS.stream().filter(p -> p.sku().equals(sku)).findFirst();
    }
}
