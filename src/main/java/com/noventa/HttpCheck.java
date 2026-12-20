package com.noventa;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Hit a running Noventa server. Exit 1 if it does not answer or the contract fails. NOVENTA_TOKEN
 * must hold an access token with the event-writer role and no analyst or admin role.
 */
public final class HttpCheck {
  private static final String VIEW =
      """
      {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"view"}
      """;
  private static final String UNKNOWN =
      """
      {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"view","ip":"203.0.113.5"}
      """;

  private HttpCheck() {}

  public static void main(String[] args) throws Exception {
    String token = System.getenv("NOVENTA_TOKEN");
    if (args.length != 1 || token == null || token.isBlank()) {
      throw new IllegalStateException(
          "usage: NOVENTA_TOKEN=<event-writer access token> HttpCheck http://127.0.0.1:4173");
    }
    String base = args[0].endsWith("/") ? args[0].substring(0, args[0].length() - 1) : args[0];
    HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    waitUntilUp(client, base);

    expect("GET /api/events", get(client, base + "/api/events", null), 405);
    expect("view without a token", post(client, base + "/api/events", VIEW, null), 401);
    expect("valid view", post(client, base + "/api/events", VIEW, token), 204);
    expect("unknown key", post(client, base + "/api/events", UNKNOWN, token), 400);
    expect("stats as event-writer", get(client, base + "/api/events/stats", token), 403);

    System.out.println(
        "GET /api/events returned 405, view without a token returned 401, valid view returned"
            + " 204, unknown key returned 400, stats as event-writer returned 403");
  }

  private static void expect(String name, HttpResponse<byte[]> response, int status) {
    if (response.statusCode() != status) {
      fail(
          name
              + " returned "
              + response.statusCode()
              + ", expected "
              + status
              + ": "
              + text(response.body()));
    }
  }

  private static void waitUntilUp(HttpClient client, String base) throws InterruptedException {
    String lastError = "no attempt";
    for (int i = 0; i < 150; i++) {
      try {
        HttpResponse<byte[]> response = get(client, base + "/api/events", null);
        if (response.statusCode() > 0) {
          return;
        }
      } catch (Exception error) {
        lastError =
            error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
      }
      Thread.sleep(200);
    }
    fail("server did not answer: " + lastError);
  }

  private static HttpResponse<byte[]> get(HttpClient client, String url, String token)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET();
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  private static HttpResponse<byte[]> post(HttpClient client, String url, String body, String token)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  private static String text(byte[] body) {
    return new String(body, StandardCharsets.UTF_8);
  }

  private static void fail(String message) {
    System.err.println(message);
    System.exit(1);
  }
}
