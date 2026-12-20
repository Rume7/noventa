package com.noventa.adapter.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keep the HTTP contract: POST /api/events, GET /api/events/stats, and 405 or 404 for everything
 * else. GET on the Swagger UI and OpenAPI paths passes only when API docs are enabled.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ContractFilter extends OncePerRequestFilter {
  private final boolean apiDocsEnabled;

  public ContractFilter(@Value("${springdoc.api-docs.enabled:false}") boolean apiDocsEnabled) {
    this.apiDocsEnabled = apiDocsEnabled;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    String path = request.getRequestURI();
    if (path == null || path.isEmpty()) {
      path = "/";
    }
    String method = request.getMethod();
    if ((path.equals("/api/events") && method.equals("POST"))
        || (path.equals("/api/events/stats") && method.equals("GET"))) {
      filterChain.doFilter(request, response);
      return;
    }
    if (apiDocsEnabled && method.equals("GET") && isApiDocsPath(path)) {
      filterChain.doFilter(request, response);
      return;
    }
    RequestBodies.discard(request);
    if (path.equals("/api/events") || path.equals("/api/events/stats") || !method.equals("GET")) {
      HttpResponses.plain(response, 405, "method not allowed");
      return;
    }
    HttpResponses.plain(response, 404, "not found");
  }

  private static boolean isApiDocsPath(String path) {
    return path.equals("/swagger-ui.html")
        || path.startsWith("/swagger-ui/")
        || path.equals("/v3/api-docs")
        || path.startsWith("/v3/api-docs/");
  }
}
