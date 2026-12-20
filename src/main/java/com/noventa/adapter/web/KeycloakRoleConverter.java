package com.noventa.adapter.web;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Map Keycloak realm roles ({@code realm_access.roles}) to Spring roles. Only the three Noventa
 * roles are mapped; every other role in the token is ignored.
 */
final class KeycloakRoleConverter implements Converter<Jwt, AbstractAuthenticationToken> {
  static final String EVENT_WRITER = "EVENT_WRITER";
  static final String ANALYST = "ANALYST";
  static final String ADMIN = "ADMIN";

  private static final Map<String, String> ROLES =
      Map.of("event-writer", EVENT_WRITER, "analyst", ANALYST, "admin", ADMIN);

  @Override
  public AbstractAuthenticationToken convert(Jwt jwt) {
    return new JwtAuthenticationToken(jwt, authorities(jwt), jwt.getSubject());
  }

  static Collection<GrantedAuthority> authorities(Jwt jwt) {
    List<GrantedAuthority> authorities = new ArrayList<>();
    if (!(jwt.getClaims().get("realm_access") instanceof Map<?, ?> realmAccess)) {
      return authorities;
    }
    if (!(realmAccess.get("roles") instanceof Collection<?> roles)) {
      return authorities;
    }
    for (Object role : roles) {
      String mapped = role instanceof String name ? ROLES.get(name) : null;
      if (mapped != null) {
        authorities.add(new SimpleGrantedAuthority("ROLE_" + mapped));
      }
    }
    return authorities;
  }
}
