package com.msalimcengiz.storefront.catalog.product;

import java.util.List;

/**
 * What a client gets for one product. {@code price} or {@code stock} is null when the service
 * behind it could not be reached; {@code degraded} names what is missing or out of date, so a
 * client never has to guess whether a null means "no data" or "no answer".
 */
public record ProductView(String sku, String name, String category, Price price, Stock stock, List<String> degraded) {}
