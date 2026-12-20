package com.noventa.adapter.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keep the HTTP contract: POST /api/events, and 405 or 404 for everything else. GET on the Swagger
 * UI and OpenAPI paths passes only when API docs are enabled.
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
    if (path.equals("/api/events") && method.equals("POST")) {
      filterChain.doFilter(request, response);
      return;
    }
    if (apiDocsEnabled && method.equals("GET") && isApiDocsPath(path)) {
      filterChain.doFilter(request, response);
      return;
    }
    discardBody(request);
    if (path.equals("/api/events") || !method.equals("GET")) {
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

  private static void discardBody(HttpServletRequest request) throws IOException {
    if (request.getHeader("Transfer-Encoding") != null) {
      drainAndClose(request);
      return;
    }
    String rawLength = request.getHeader("Content-Length");
    if (rawLength == null) {
      return;
    }
    int length;
    try {
      length = Integer.parseInt(rawLength);
    } catch (NumberFormatException error) {
      drainAndClose(request);
      return;
    }
    if (length < 0 || length > 65536) {
      drainAndClose(request);
      return;
    }
    if (length > 0) {
      drain(request.getInputStream(), length);
    }
  }

  private static void drain(InputStream in, int length) throws IOException {
    in.readNBytes(length);
  }

  private static void drainAndClose(HttpServletRequest request) {
    try {
      request.getInputStream().close();
    } catch (IOException ignored) {
      // The client already dropped the body.
    }
  }
}
