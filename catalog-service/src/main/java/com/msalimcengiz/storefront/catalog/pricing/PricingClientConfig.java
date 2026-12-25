package com.msalimcengiz.storefront.catalog.pricing;

import com.msalimcengiz.storefront.catalog.CatalogProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

@Configuration
class PricingClientConfig {

    /**
     * Built from Spring Boot's RestClient.Builder, so the calls are measured and carry the trace
     * headers. The read timeout is the time limit of one attempt: without it a hanging
     * pricing-service would hold a request (and a bulkhead slot) for as long as it liked.
     */
    @Bean
    PricingApi pricingApi(RestClient.Builder builder, CatalogProperties properties) {
        var pricing = properties.pricing();
        var settings = HttpClientSettings.defaults()
                .withConnectTimeout(pricing.connectTimeout())
                .withReadTimeout(pricing.readTimeout());
        RestClient client = builder
                .baseUrl(pricing.baseUrl())
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(settings))
                .build();
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build().createClient(PricingApi.class);
    }
}
