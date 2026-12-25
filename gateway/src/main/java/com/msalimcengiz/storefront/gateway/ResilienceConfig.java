package com.msalimcengiz.storefront.gateway;

import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import java.time.Duration;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4jBulkheadProvider;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4jBulkheadConfigurationBuilder;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JConfigBuilder;
import org.springframework.cloud.client.circuitbreaker.Customizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ResilienceConfig {

    /**
     * Used by the CircuitBreaker route filter. Two things in one: a time limit for the whole
     * exchange with the backend (retries included), and a circuit that opens when the backend
     * keeps failing, so the gateway answers with the fallback at once instead of waiting.
     */
    @Bean
    Customizer<ReactiveResilience4JCircuitBreakerFactory> circuitBreakerDefaults(GatewayResilienceProperties p) {
        return factory -> factory.configureDefault(id -> new Resilience4JConfigBuilder(id)
                .circuitBreakerConfig(CircuitBreakerConfig.custom()
                        .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                        .slidingWindowSize(p.slidingWindowSize())
                        .minimumNumberOfCalls(p.minimumNumberOfCalls())
                        .failureRateThreshold(p.failureRateThreshold())
                        .waitDurationInOpenState(p.waitInOpenState())
                        .automaticTransitionFromOpenToHalfOpenEnabled(true)
                        .permittedNumberOfCallsInHalfOpenState(p.permittedCallsInHalfOpenState())
                        // The gateway refusing a call says nothing about the backend's health.
                        .ignoreExceptions(BulkheadFullException.class)
                        .build())
                .timeLimiterConfig(TimeLimiterConfig.custom().timeoutDuration(p.timeout()).build())
                .build());
    }

    /**
     * Spring Cloud CircuitBreaker puts a semaphore bulkhead inside every circuit breaker, and its
     * default is 25 calls in flight. Left alone, 30 slow requests are enough to have calls
     * refused, counted as failures, and the circuit opened on a healthy backend. So the limit is
     * set here on purpose: high enough for normal traffic, and still a bound on how many requests
     * can pile up on a backend that has stopped answering.
     */
    @Bean
    Customizer<ReactiveResilience4jBulkheadProvider> bulkheadDefaults(GatewayResilienceProperties p) {
        return provider -> provider.configureDefault(id -> new Resilience4jBulkheadConfigurationBuilder()
                .bulkheadConfig(BulkheadConfig.custom()
                        .maxConcurrentCalls(p.maxConcurrentCalls())
                        .maxWaitDuration(Duration.ZERO)
                        .build())
                .build());
    }
}
