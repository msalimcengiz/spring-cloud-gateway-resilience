package com.msalimcengiz.storefront.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** The server with the repository's own config files, plus an overrides directory as in docker-compose.yml. */
@SpringBootTest
@AutoConfigureMockMvc
class ConfigServerTest {

    static Path overrides;

    @DynamicPropertySource
    static void locations(DynamicPropertyRegistry registry) throws Exception {
        overrides = Files.createTempDirectory("config-overrides");
        Files.writeString(overrides.resolve("gateway.yml"), "gateway.rate-limit.burst-capacity: 3\n");
        registry.add("spring.cloud.config.server.native.search-locations",
                () -> "file:../config-repo,file:" + overrides.toAbsolutePath());
    }

    @Autowired MockMvc mvc;

    @Test
    void the_gateway_gets_its_rate_limit_and_the_catalog_instances() throws Exception {
        mvc.perform(get("/gateway/default")).andExpect(status().isOk())
                .andExpect(jsonPath("$.propertySources[?(@.name =~ /.*config-repo.gateway.yml/)].source['gateway.rate-limit.replenish-rate']").value(20))
                .andExpect(jsonPath("$.propertySources[?(@.name =~ /.*config-repo.gateway.yml/)].source['spring.cloud.discovery.client.simple.instances.catalog[1].uri']")
                        .value("http://catalog-b:8080"));
    }

    @Test
    void a_file_in_the_overrides_directory_comes_first_so_its_values_win() throws Exception {
        mvc.perform(get("/gateway/default")).andExpect(status().isOk())
                .andExpect(jsonPath("$.propertySources[0].source['gateway.rate-limit.burst-capacity']").value(3))
                .andExpect(jsonPath("$.propertySources[1].source['gateway.rate-limit.burst-capacity']").value(40));
    }

    @Test
    void the_catalog_service_gets_the_addresses_of_its_backends() throws Exception {
        mvc.perform(get("/catalog-service/default")).andExpect(status().isOk())
                .andExpect(jsonPath("$.propertySources[0].source['catalog.pricing.base-url']").value("http://pricing:8080"))
                .andExpect(jsonPath("$.propertySources[0].source['spring.grpc.client.channel.inventory.target']").value("static://inventory:9090"));
    }
}
