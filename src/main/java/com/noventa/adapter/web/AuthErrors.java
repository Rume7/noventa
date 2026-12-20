package com.noventa.adapter.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * 401 and 403 in the contract's shape: fixed plain-text bodies, no-store, and a bare {@code
 * WWW-Authenticate} challenge that never says why a token failed.
 */
final class AuthErrors implements AuthenticationEntryPoint, AccessDeniedHandler {
  private final WebMetrics metrics;

  AuthErrors(WebMetrics metrics) {
    this.metrics = metrics;
  }

  @Override
  public void commence(
      HttpServletRequest request,
      HttpServletResponse response,
      AuthenticationException authException)
      throws IOException {
    RequestBodies.discard(request);
    metrics.authFailure(401);
    response.setHeader(
        "WWW-Authenticate",
        authException instanceof InvalidBearerTokenException
            ? "Bearer error=\"invalid_token\""
            : "Bearer");
    HttpResponses.plain(response, 401, "unauthorized");
  }

  @Override
  public void handle(
      HttpServletRequest request,
      HttpServletResponse response,
      AccessDeniedException accessDeniedException)
      throws IOException {
    RequestBodies.discard(request);
    metrics.authFailure(403);
    response.setHeader("WWW-Authenticate", "Bearer error=\"insufficient_scope\"");
    HttpResponses.plain(response, 403, "forbidden");
  }
}
