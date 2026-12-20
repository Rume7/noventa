package com.noventa;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Hit a running Noventa server. Exit 1 if it does not answer or the contract fails. */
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
    if (args.length != 1) {
      throw new IllegalStateException("usage: HttpCheck http://127.0.0.1:4173");
    }
    String base = args[0].endsWith("/") ? args[0].substring(0, args[0].length() - 1) : args[0];
    HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    waitUntilUp(client, base);

    HttpResponse<byte[]> getEvents = get(client, base + "/api/events");
    if (getEvents.statusCode() != 405) {
      fail("GET /api/events returned " + getEvents.statusCode() + ", expected 405");
    }

    HttpResponse<byte[]> view = post(client, base + "/api/events", VIEW);
    if (view.statusCode() != 204) {
      fail("valid view returned " + view.statusCode() + ", expected 204: " + text(view.body()));
    }

    HttpResponse<byte[]> unknown = post(client, base + "/api/events", UNKNOWN);
    if (unknown.statusCode() != 400) {
      fail(
          "unknown key returned "
              + unknown.statusCode()
              + ", expected 400: "
              + text(unknown.body()));
    }

    System.out.println(
        "GET /api/events returned 405, valid view returned 204, unknown key returned 400");
  }

  private static void waitUntilUp(HttpClient client, String base) throws InterruptedException {
    String lastError = "no attempt";
    for (int i = 0; i < 50; i++) {
      try {
        HttpResponse<byte[]> response = get(client, base + "/api/events");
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

  private static HttpResponse<byte[]> get(HttpClient client, String url) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET().build();
    return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
  }

  private static HttpResponse<byte[]> post(HttpClient client, String url, String body)
      throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build();
    return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
  }

  private static String text(byte[] body) {
    return new String(body, StandardCharsets.UTF_8);
  }

  private static void fail(String message) {
    System.err.println(message);
    System.exit(1);
  }
}
