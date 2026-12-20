package com.noventa.adapter.web;

import com.nimbusds.jose.jwk.JWKSet;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.stereotype.Component;

/**
 * Readiness: the issuer's JWK set answers with at least one key. Without it no token can be
 * validated, so every API request would get 401. Results are cached so probes do not load the
 * issuer. The same result is exported as the {@code noventa_jwks_up} gauge for alerting.
 */
@Component("jwksHealthIndicator")
class JwkSetHealthIndicator implements HealthIndicator {
  private static final Duration TIMEOUT = Duration.ofSeconds(2);

  private final URI jwkSetUri;
  private final Duration cacheFor;
  private final HttpClient client;
  private volatile Health last;
  private volatile Instant checkedAt = Instant.MIN;

  JwkSetHealthIndicator(
      @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") URI jwkSetUri,
      @Value("${noventa.health.jwks-cache:10s}") Duration cacheFor,
      MeterRegistry registry) {
    this.jwkSetUri = jwkSetUri;
    this.cacheFor = cacheFor;
    this.client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    Gauge.builder("noventa.jwks.up", this, JwkSetHealthIndicator::up)
        .description("1 when the issuer's JWK set answers with at least one key, else 0")
        .register(registry);
  }

  private static double up(JwkSetHealthIndicator indicator) {
    return Status.UP.equals(indicator.health().getStatus()) ? 1 : 0;
  }

  @Override
  public Health health() {
    Instant now = Instant.now();
    Health cached = last;
    if (cached != null && now.isBefore(checkedAt.plus(cacheFor))) {
      return cached;
    }
    Health fresh = check();
    last = fresh;
    checkedAt = now;
    return fresh;
  }

  private Health check() {
    HttpRequest request = HttpRequest.newBuilder(jwkSetUri).timeout(TIMEOUT).GET().build();
    try {
      HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        return Health.down().withDetail("status", response.statusCode()).build();
      }
      int keys = JWKSet.parse(response.body()).getKeys().size();
      return keys > 0 ? Health.up().build() : Health.down().withDetail("keys", 0).build();
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      return Health.down().build();
    } catch (Exception error) {
      return Health.down().withDetail("error", error.getClass().getSimpleName()).build();
    }
  }
}
