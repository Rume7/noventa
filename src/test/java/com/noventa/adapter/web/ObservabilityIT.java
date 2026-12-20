package com.noventa.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.noventa.NoventaApplication;
import com.noventa.TestJwts;
import com.noventa.adapter.persistence.SqliteEventStore;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ObservabilityIT {
  private static final String VIEW =
      """
      {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"view"}
      """;

  @TempDir Path root;

  private ConfigurableApplicationContext context;
  private HttpClient client;
  private TestJwts jwts;
  private String api;
  private String management;

  @BeforeEach
  void setUp() throws Exception {
    jwts = new TestJwts();
    SpringApplication app = new SpringApplication(NoventaApplication.class);
    app.setRegisterShutdownHook(false);
    List<String> args = new ArrayList<>(jwts.serverArgs());
    args.add("--server.port=0");
    args.add("--server.address=127.0.0.1");
    args.add("--management.server.port=0");
    args.add("--management.server.address=127.0.0.1");
    args.add("--noventa.health.jwks-cache=0s");
    args.add("--noventa.events-db=" + root.resolve("events.sqlite").toAbsolutePath());
    context = app.run(args.toArray(String[]::new));
    int apiPort = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    String managementPort = context.getEnvironment().getProperty("local.management.port");
    api = "http://127.0.0.1:" + apiPort;
    management = "http://127.0.0.1:" + managementPort;
    client = HttpClient.newHttpClient();
  }

  @AfterEach
  void tearDown() throws Exception {
    if (context != null) {
      context.close();
    }
    jwts.close();
  }

  @Test
  void probesAnswerOnTheManagementPortWithoutAToken() throws Exception {
    HttpResponse<String> liveness = get(management + "/actuator/health/liveness", null);
    assertEquals(200, liveness.statusCode());
    assertEquals("UP", json(liveness).get("status").asString());

    HttpResponse<String> readiness = get(management + "/actuator/health/readiness", null);
    assertEquals(200, readiness.statusCode(), readiness.body());
    JsonNode components = json(readiness).get("components");
    for (String component : List.of("readinessState", "db", "jwks")) {
      assertEquals("UP", components.get(component).get("status").asString(), component);
    }
  }

  @Test
  void readinessFailsWhenTheIssuerKeysAreUnreachable() throws Exception {
    jwts.close();
    HttpResponse<String> readiness = get(management + "/actuator/health/readiness", null);
    assertEquals(503, readiness.statusCode());
    assertEquals("DOWN", json(readiness).get("components").get("jwks").get("status").asString());
    assertEquals(200, get(management + "/actuator/health/liveness", null).statusCode());
    String scrape = get(management + "/actuator/prometheus", null).body();
    assertEquals(0.0, value(scrape, "noventa_jwks_up", Map.of()));
  }

  @Test
  void theApiPortDoesNotServeActuator() throws Exception {
    for (String path :
        List.of("/actuator", "/actuator/health", "/actuator/prometheus", "/actuator/env")) {
      HttpResponse<String> response = get(api + path, null);
      assertEquals(404, response.statusCode(), path);
      assertEquals("not found", response.body(), path);
    }
  }

  @Test
  void onlyHealthAndPrometheusAreExposed() throws Exception {
    for (String path : List.of("/actuator/env", "/actuator/beans", "/actuator/heapdump")) {
      assertEquals(404, get(management + path, null).statusCode(), path);
    }
  }

  @Test
  void metricsCountEventsRejectionsAuthAndStoreFailures() throws Exception {
    String writer = jwts.token("event-writer");
    assertEquals(204, post(VIEW, writer).statusCode());
    assertEquals(204, post(VIEW, writer).statusCode());
    assertEquals(400, post("{", writer).statusCode());
    assertEquals(400, post("[]", writer).statusCode());
    assertEquals(400, post(VIEW.replace("}", ",\"ip\":\"203.0.113.5\"}"), writer).statusCode());
    assertEquals(400, post(VIEW.replace("family", "crowd"), writer).statusCode());
    assertEquals(400, post(VIEW.replace("\"view\"", "\"click_out\""), writer).statusCode());
    assertEquals(413, post("x".repeat(2049), writer).statusCode());
    assertEquals(401, post(VIEW, null).statusCode());
    assertEquals(403, post(VIEW, jwts.token("analyst")).statusCode());
    context.getBean(SqliteEventStore.class).close();
    assertEquals(500, post(VIEW, writer).statusCode());
    assertEquals(500, get(api + "/api/events/stats", jwts.token("analyst")).statusCode());

    HttpResponse<String> scrape = get(management + "/actuator/prometheus", null);
    assertEquals(200, scrape.statusCode());
    String text = scrape.body();
    assertEquals(
        2.0,
        value(text, "noventa_events_stored_total", Map.of("action", "view", "trigger", "ask")));
    for (String reason :
        List.of(
            "json", "not_object", "unknown_fields", "invalid_field", "action_rule", "too_large")) {
      assertEquals(
          1.0, value(text, "noventa_events_rejected_total", Map.of("reason", reason)), reason);
    }
    assertEquals(1.0, value(text, "noventa_auth_failures_total", Map.of("status", "401")));
    assertEquals(1.0, value(text, "noventa_auth_failures_total", Map.of("status", "403")));
    assertEquals(1.0, value(text, "noventa_store_failures_total", Map.of("operation", "write")));
    assertEquals(1.0, value(text, "noventa_store_failures_total", Map.of("operation", "read")));
    assertEquals(2.0, value(text, "noventa_store_writes_seconds_count", Map.of()));
    assertEquals(2.0, value(text, "noventa_events_stored_total", Map.of("application", "noventa")));
    assertEquals(1.0, value(text, "noventa_jwks_up", Map.of()));
    assertTrue(text.contains("jvm_memory_used_bytes"));
    assertFalse(text.contains("session-1234"));
    assertFalse(text.contains("place_a"));
    assertFalse(text.contains("203.0.113.5"));
  }

  @Test
  void sharingTheApiPortNeverOpensTheApi() throws Exception {
    int port;
    try (ServerSocket socket = new ServerSocket(0)) {
      port = socket.getLocalPort();
    }
    context.close();
    SpringApplication app = new SpringApplication(NoventaApplication.class);
    app.setRegisterShutdownHook(false);
    List<String> args = new ArrayList<>(jwts.serverArgs());
    args.add("--server.port=" + port);
    args.add("--server.address=127.0.0.1");
    args.add("--management.server.port=" + port);
    args.add("--noventa.events-db=" + root.resolve("shared.sqlite").toAbsolutePath());
    context = app.run(args.toArray(String[]::new));
    api = "http://127.0.0.1:" + port;
    assertEquals(401, post(VIEW, null).statusCode());
    assertEquals(401, get(api + "/api/events/stats", null).statusCode());
    assertEquals(404, get(api + "/actuator/health", null).statusCode());
  }

  /** Sum of every sample of {@code name} whose labels include {@code labels}. */
  private static double value(String scrape, String name, Map<String, String> labels) {
    double sum = 0;
    boolean found = false;
    for (String line : scrape.split("\n")) {
      if (line.startsWith("#") || !(line.startsWith(name + "{") || line.startsWith(name + " "))) {
        continue;
      }
      Map<String, String> actual = new LinkedHashMap<>();
      int open = line.indexOf('{');
      int close = line.lastIndexOf('}');
      if (open >= 0 && close > open) {
        for (String pair : line.substring(open + 1, close).split(",")) {
          int equals = pair.indexOf('=');
          if (equals > 0) {
            actual.put(pair.substring(0, equals), pair.substring(equals + 2, pair.length() - 1));
          }
        }
      }
      if (actual.entrySet().containsAll(labels.entrySet())) {
        sum += Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1));
        found = true;
      }
    }
    assertTrue(found, "no sample for " + name + " " + labels);
    return sum;
  }

  private static JsonNode json(HttpResponse<String> response) {
    return JsonMapper.builder().build().readTree(response.body());
  }

  private HttpResponse<String> get(String url, String token) throws Exception {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).GET();
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String body, String token) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(api + "/api/events"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
