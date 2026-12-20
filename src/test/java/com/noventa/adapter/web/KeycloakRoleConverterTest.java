package com.noventa.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class KeycloakRoleConverterTest {
  @Test
  void mapsTheNoventaRealmRoles() {
    Jwt jwt = jwt(Map.of("roles", List.of("event-writer", "analyst", "admin")));
    assertEquals(List.of("ROLE_EVENT_WRITER", "ROLE_ANALYST", "ROLE_ADMIN"), names(jwt));
  }

  @Test
  void ignoresOtherRoles() {
    Jwt jwt = jwt(Map.of("roles", List.of("offline_access", "uma_authorization", "Admin", 7)));
    assertEquals(List.of(), names(jwt));
  }

  @Test
  void missingOrMalformedClaimsGrantNothing() {
    assertEquals(List.of(), names(jwt(null)));
    assertEquals(List.of(), names(jwt(Map.of())));
    assertEquals(List.of(), names(jwt(Map.of("roles", "admin"))));
  }

  @Test
  void convertKeepsTheSubjectAsTheName() {
    Jwt jwt = jwt(Map.of("roles", List.of("analyst")));
    assertEquals("caller-1", new KeycloakRoleConverter().convert(jwt).getName());
  }

  private static List<String> names(Jwt jwt) {
    return KeycloakRoleConverter.authorities(jwt).stream()
        .map(GrantedAuthority::getAuthority)
        .toList();
  }

  private static Jwt jwt(Map<String, Object> realmAccess) {
    Jwt.Builder builder =
        Jwt.withTokenValue("token")
            .header("alg", "RS256")
            .subject("caller-1")
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60));
    if (realmAccess != null) {
      builder.claim("realm_access", realmAccess);
    }
    return builder.build();
  }
}
