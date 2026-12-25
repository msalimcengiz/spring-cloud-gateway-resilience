package com.msalimcengiz.storefront.catalog.web;

import com.msalimcengiz.storefront.catalog.product.Product;
import com.msalimcengiz.storefront.catalog.product.ProductService;
import com.msalimcengiz.storefront.catalog.product.ProductView;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ProductController {

    private final ProductService products;

    ProductController(ProductService products) {
        this.products = products;
    }

    @GetMapping("/products")
    List<Product> list() {
        return products.list();
    }

    @GetMapping("/products/{sku}")
    ResponseEntity<?> view(@PathVariable String sku) {
        return products.view(sku)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> {
                    var problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "No product with SKU " + sku + ".");
                    problem.setProperty("code", "product_not_found");
                    return ResponseEntity.of(problem).build();
                });
    }

    /** Who the caller is, as this service sees it: proof that the gateway passed the token on. */
    @GetMapping("/whoami")
    Map<String, Object> whoami(JwtAuthenticationToken token, @AuthenticationPrincipal Jwt jwt) {
        return Map.of(
                "user", String.valueOf(jwt.getClaimAsString("preferred_username")),
                "subject", String.valueOf(jwt.getSubject()),
                "roles", token.getAuthorities().stream().map(GrantedAuthority::getAuthority).filter(a -> a.startsWith("ROLE_")).sorted().toList(),
                "servedBy", System.getenv().getOrDefault("HOSTNAME", "local"));
    }
}
