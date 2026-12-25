package com.msalimcengiz.storefront.catalog.web;

import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Puts the trace id on the response, so a slow or failed request can be looked up in the tracing UI. */
@Component
class TraceIdFilter extends OncePerRequestFilter {

    private final ObjectProvider<Tracer> tracer;

    TraceIdFilter(ObjectProvider<Tracer> tracer) {
        this.tracer = tracer;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var current = tracer.getIfAvailable();
        if (current != null && current.currentSpan() != null) {
            response.setHeader("X-Trace-Id", current.currentSpan().context().traceId());
        }
        chain.doFilter(request, response);
    }
}
