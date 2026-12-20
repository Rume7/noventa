package com.noventa;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

/** A stand-in Keycloak realm: serves a JWK set over HTTP and signs access tokens. */
public final class TestJwts implements AutoCloseable {
  public static final String ISSUER = "https://keycloak.test/realms/noventa";
  public static final String AUDIENCE = "noventa-api";

  private final RSAKey key;
  private final RSAKey foreignKey;
  private final HttpServer server;

  public TestJwts() throws Exception {
    key = new RSAKeyGenerator(2048).keyID("noventa-test").generate();
    foreignKey = new RSAKeyGenerator(2048).keyID("noventa-test").generate();
    byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/certs",
        exchange -> {
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, jwks.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(jwks);
          }
        });
    server.start();
  }

  /** Arguments that point the server at this realm. */
  public List<String> serverArgs() {
    return List.of(
        "--spring.security.oauth2.resourceserver.jwt.issuer-uri=" + ISSUER,
        "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:"
            + server.getAddress().getPort()
            + "/certs",
        "--spring.security.oauth2.resourceserver.jwt.audiences=" + AUDIENCE);
  }

  public String token(String... roles) {
    return sign(key, ISSUER, AUDIENCE, Instant.now().plusSeconds(300), roles);
  }

  public String expiredToken(String... roles) {
    return sign(key, ISSUER, AUDIENCE, Instant.now().minusSeconds(600), roles);
  }

  public String tokenFromIssuer(String issuer, String... roles) {
    return sign(key, issuer, AUDIENCE, Instant.now().plusSeconds(300), roles);
  }

  public String tokenForAudience(String audience, String... roles) {
    return sign(key, ISSUER, audience, Instant.now().plusSeconds(300), roles);
  }

  /** Same kid, different key: the signature cannot verify. */
  public String tokenSignedByAnotherKey(String... roles) {
    return sign(foreignKey, ISSUER, AUDIENCE, Instant.now().plusSeconds(300), roles);
  }

  private static String sign(
      RSAKey signer, String issuer, String audience, Instant expiry, String... roles) {
    Instant issuedAt = expiry.minusSeconds(300);
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .issuer(issuer)
            .audience(audience)
            .subject("test-user")
            .issueTime(Date.from(issuedAt))
            .notBeforeTime(Date.from(issuedAt))
            .expirationTime(Date.from(expiry))
            .claim("realm_access", Map.of("roles", List.of(roles)))
            .build();
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(signer.getKeyID())
                .type(JOSEObjectType.JWT)
                .build(),
            claims);
    try {
      jwt.sign(new RSASSASigner(signer));
    } catch (Exception error) {
      throw new IllegalStateException(error);
    }
    return jwt.serialize();
  }

  @Override
  public void close() throws IOException {
    server.stop(0);
  }
}
