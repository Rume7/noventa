package com.noventa.adapter.web;

import static com.noventa.adapter.web.KeycloakRoleConverter.ADMIN;
import static com.noventa.adapter.web.KeycloakRoleConverter.ANALYST;
import static com.noventa.adapter.web.KeycloakRoleConverter.EVENT_WRITER;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Every API request needs a valid JWT from the configured issuer, except the API docs, which only
 * exist with the local profile. The private management port needs none. Stateless: no sessions,
 * cookies, or CSRF tokens.
 */
@Configuration
class SecurityConfig {
  /**
   * Health and metrics on the separate management port need no token: that port is private. The
   * matcher compares the socket's local port, which a caller cannot spoof with headers, and matches
   * nothing if the management port is the API port.
   */
  @Bean
  @Order(1)
  SecurityFilterChain managementSecurity(HttpSecurity http, Environment environment)
      throws Exception {
    RequestMatcher managementPort =
        request -> {
          String management = environment.getProperty("local.management.port");
          return management != null
              && !management.equals(environment.getProperty("local.server.port"))
              && management.equals(Integer.toString(request.getLocalPort()));
        };
    http.securityMatcher(managementPort)
        .httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(requests -> requests.anyRequest().permitAll());
    return http.build();
  }

  @Bean
  @Order(2)
  SecurityFilterChain apiSecurity(HttpSecurity http, WebMetrics metrics) throws Exception {
    AuthErrors errors = new AuthErrors(metrics);
    http.csrf(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(requests ->
            requests
                .requestMatchers(HttpMethod.POST, "/api/events")
                .hasRole(EVENT_WRITER)
                .requestMatchers(HttpMethod.GET, "/api/events/stats")
                .hasAnyRole(ANALYST, ADMIN)
                .requestMatchers(
                    HttpMethod.GET,
                    "/swagger-ui.html",
                    "/swagger-ui/**",
                    "/v3/api-docs",
                    "/v3/api-docs/**")
                .permitAll()
                .anyRequest()
                .denyAll())
        .oauth2ResourceServer(server ->
            server
                .jwt(jwt -> jwt.jwtAuthenticationConverter(new KeycloakRoleConverter()))
                .authenticationEntryPoint(errors)
                .accessDeniedHandler(errors))
        .exceptionHandling(
            exceptions -> exceptions.authenticationEntryPoint(errors).accessDeniedHandler(errors));
    return http.build();
  }
}
