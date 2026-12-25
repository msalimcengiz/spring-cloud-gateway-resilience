package com.msalimcengiz.storefront.gateway;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

/**
 * Where the CircuitBreaker filter forwards a request it could not complete: the backend failed,
 * took too long, or its circuit is open. The client gets a short, well-formed 503 it can act on
 * instead of a hanging connection or a stack trace.
 */
@RestController
class FallbackController {

    private static final Logger log = LoggerFactory.getLogger(FallbackController.class);

    @RequestMapping("/fallback/catalog")
    ResponseEntity<ProblemDetail> catalogUnavailable(ServerWebExchange exchange) {
        // The client gets no detail; the log gets the reason. An open circuit is not news each time.
        Throwable cause = exchange.getAttribute(ServerWebExchangeUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR);
        if (cause instanceof CallNotPermittedException) {
            log.debug("Fallback for {}: circuit open", exchange.getRequest().getPath());
        } else {
            log.warn("Fallback for {}: {}", exchange.getRequest().getPath(), String.valueOf(cause));
        }
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "The catalog is not answering right now. Try again in a few seconds.");
        problem.setType(URI.create("about:blank"));
        problem.setProperty("code", "catalog_unavailable");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header("Retry-After", "5")
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
