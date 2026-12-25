package com.msalimcengiz.storefront.catalog.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.msalimcengiz.storefront.catalog.inventory.InventoryClient;
import com.msalimcengiz.storefront.catalog.pricing.PricingClient;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProductServiceTest {

    private final PricingClient pricing = mock(PricingClient.class);
    private final InventoryClient inventory = mock(InventoryClient.class);
    private final ProductService service = new ProductService(new ProductCatalog(), pricing, inventory);

    private static final Price PRICE = new Price(new BigDecimal("129.90"), "TRY", false);
    private static final Stock STOCK = new Stock(7, "IST-1");

    @Test
    void a_complete_page_has_price_and_stock_and_nothing_degraded() {
        when(pricing.price("KB-100")).thenReturn(Optional.of(PRICE));
        when(inventory.stock("KB-100")).thenReturn(Optional.of(STOCK));

        var view = service.view("KB-100").orElseThrow();

        assertThat(view.name()).isEqualTo("Mechanical keyboard");
        assertThat(view.price()).isEqualTo(PRICE);
        assertThat(view.stock()).isEqualTo(STOCK);
        assertThat(view.degraded()).isEmpty();
    }

    @Test
    void without_a_price_the_page_is_still_served_and_says_what_is_missing() {
        when(pricing.price("KB-100")).thenReturn(Optional.empty());
        when(inventory.stock("KB-100")).thenReturn(Optional.of(STOCK));

        var view = service.view("KB-100").orElseThrow();

        assertThat(view.price()).isNull();
        assertThat(view.stock()).isEqualTo(STOCK);
        assertThat(view.degraded()).containsExactly("price");
    }

    @Test
    void a_stale_price_is_shown_and_marked() {
        when(pricing.price("KB-100")).thenReturn(Optional.of(PRICE.asStale()));
        when(inventory.stock("KB-100")).thenReturn(Optional.of(STOCK));

        var view = service.view("KB-100").orElseThrow();

        assertThat(view.price().amount()).isEqualByComparingTo("129.90");
        assertThat(view.price().stale()).isTrue();
        assertThat(view.degraded()).containsExactly("price-stale");
    }

    @Test
    void with_both_services_gone_the_product_itself_is_still_served() {
        when(pricing.price(anyString())).thenReturn(Optional.empty());
        when(inventory.stock(anyString())).thenReturn(Optional.empty());

        var view = service.view("MS-200").orElseThrow();

        assertThat(view.name()).isEqualTo("Wireless mouse");
        assertThat(view.degraded()).containsExactly("price", "stock");
    }

    @Test
    void an_unknown_sku_calls_nobody() {
        assertThat(service.view("NOPE")).isEmpty();
        verifyNoInteractions(pricing, inventory);
    }
}
