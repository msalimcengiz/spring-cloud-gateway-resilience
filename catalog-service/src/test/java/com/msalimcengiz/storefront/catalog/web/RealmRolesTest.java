package com.msalimcengiz.storefront.catalog.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class RealmRolesTest {

    private final SecurityConfig.RealmRoles converter = new SecurityConfig.RealmRoles();

    @Test
    void keycloak_realm_roles_become_spring_authorities() {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("alice")
                .claim("realm_access", Map.of("roles", List.of("admin", "customer"))).build();

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_ADMIN", "ROLE_CUSTOMER");
    }

    @Test
    void a_token_without_roles_has_no_authorities() {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("alice").build();

        assertThat(converter.convert(jwt)).isEmpty();
    }
}
