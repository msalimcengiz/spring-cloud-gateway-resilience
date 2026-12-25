package com.msalimcengiz.storefront.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class PriceControllerTest {

    @Autowired MockMvc mvc;
    @Autowired Faults faults;

    @BeforeEach
    void reset() {
        faults.reset();
    }

    @Test
    void a_sku_always_has_the_same_price() throws Exception {
        mvc.perform(get("/prices/KB-100")).andExpect(status().isOk())
                .andExpect(jsonPath("$.sku").value("KB-100"))
                .andExpect(jsonPath("$.currency").value("TRY"))
                .andExpect(jsonPath("$.amount").value(PriceController.priceOf("KB-100").doubleValue()));
        assertThat(PriceController.priceOf("KB-100")).isEqualTo(PriceController.priceOf("KB-100")).isBetween(
                new java.math.BigDecimal("10.00"), new java.math.BigDecimal("509.99"));
    }

    @Test
    void when_told_to_be_down_it_answers_503_and_counts_the_request() throws Exception {
        mvc.perform(post("/admin/faults").contentType(MediaType.APPLICATION_JSON).content("{\"down\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.down").value(true));

        mvc.perform(get("/prices/KB-100")).andExpect(status().isServiceUnavailable());

        mvc.perform(get("/admin/stats")).andExpect(jsonPath("$.requests").value(1)).andExpect(jsonPath("$.failed").value(1));
    }

    @Test
    void an_empty_fault_request_clears_the_faults() throws Exception {
        faults.set(new Faults.Settings(true, null, null));

        mvc.perform(post("/admin/faults")).andExpect(status().isOk()).andExpect(jsonPath("$.down").value(false));

        mvc.perform(get("/prices/KB-100")).andExpect(status().isOk());
    }
}
