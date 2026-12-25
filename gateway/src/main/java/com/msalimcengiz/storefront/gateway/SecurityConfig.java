package com.msalimcengiz.storefront.gateway;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import reactor.core.publisher.Mono;

/**
 * The gateway is an OAuth2 resource server: a request needs a valid JWT from Keycloak before any
 * route is tried. The Authorization header is then passed to the backend unchanged, and the
 * backend validates it again.
 */
@Configuration
class SecurityConfig {

    @Bean
    SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        var jwtConverter = new JwtAuthenticationConverter();
        jwtConverter.setPrincipalClaimName("preferred_username");
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable) // bearer tokens only: no cookies, no session
                .authorizeExchange(exchanges -> exchanges
                        // Served only on the management port, which is not published; on the public port this path does not exist.
                        .pathMatchers("/actuator/**").permitAll()
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt ->
                        jwt.jwtAuthenticationConverter(new ReactiveJwtAuthenticationConverterAdapter(jwtConverter))))
                .build();
    }

    /** One rate-limit bucket per user. Security runs first, so there is always a principal here. */
    @Bean
    KeyResolver userKeyResolver() {
        return exchange -> exchange.getPrincipal().map(java.security.Principal::getName).switchIfEmpty(Mono.just("anonymous"));
    }
}
