package com.msalimcengiz.storefront.gateway;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The circuit breaker and time limit the gateway puts around a backend. */
@ConfigurationProperties("gateway.resilience")
public record GatewayResilienceProperties(
        Duration timeout,
        int maxConcurrentCalls,
        int slidingWindowSize,
        int minimumNumberOfCalls,
        float failureRateThreshold,
        Duration waitInOpenState,
        int permittedCallsInHalfOpenState) {}
