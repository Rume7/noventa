package com.noventa.adapter.web;

import static com.noventa.adapter.web.KeycloakRoleConverter.ADMIN;
import static com.noventa.adapter.web.KeycloakRoleConverter.ANALYST;
import static com.noventa.adapter.web.KeycloakRoleConverter.EVENT_WRITER;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Every request needs a valid JWT from the configured issuer, except the API docs, which only exist
 * with the local profile. Stateless: no sessions, cookies, or CSRF tokens.
 */
@Configuration
class SecurityConfig {
  @Bean
  SecurityFilterChain apiSecurity(HttpSecurity http) throws Exception {
    AuthErrors errors = new AuthErrors();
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
