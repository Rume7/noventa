package com.noventa.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.noventa.NoventaApplication;
import com.noventa.TestJwts;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ApiDocsServerIT {
  @TempDir Path root;

  private ConfigurableApplicationContext context;
  private HttpClient client;
  private String base;
  private TestJwts jwts;

  @BeforeEach
  void setUp() throws Exception {
    jwts = new TestJwts();
    SpringApplication app = new SpringApplication(NoventaApplication.class);
    app.setRegisterShutdownHook(false);
    List<String> args = new ArrayList<>(jwts.serverArgs());
    args.add("--server.port=0");
    args.add("--server.address=127.0.0.1");
    args.add("--spring.profiles.active=local");
    args.add("--noventa.events-db=" + root.resolve("events.sqlite").toAbsolutePath());
    context = app.run(args.toArray(String[]::new));
    int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    base = "http://127.0.0.1:" + port;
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
  void openApiSpecDescribesTheEventsEndpoint() throws Exception {
    HttpResponse<String> response = send("GET", "/v3/api-docs", null);
    assertEquals(200, response.statusCode());
    assertTrue(
        response.headers().firstValue("content-type").orElse("").startsWith("application/json"));
    assertTrue(response.body().contains("\"/api/events\""));
    assertTrue(response.body().contains("\"title\":\"Noventa\""));
    assertTrue(response.body().contains("\"session_id\""));
    assertTrue(response.body().contains("\"/api/events/stats\""));
    assertTrue(response.body().contains("\"bearer-jwt\""));
  }

  @Test
  void openApiSpecMatchesTheCommittedContract() throws Exception {
    HttpResponse<String> response = send("GET", "/v3/api-docs", null);
    assertEquals(200, response.statusCode());
    JsonMapper mapper = JsonMapper.builder().build();
    ObjectNode actual = (ObjectNode) mapper.readTree(response.body());
    actual.remove("servers");
    Path generated = Path.of("target", "openapi.json");
    Files.createDirectories(generated.getParent());
    Files.writeString(
        generated, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(actual) + "\n");
    JsonNode expected = mapper.readTree(Files.readString(Path.of("docs", "openapi.json")));
    assertEquals(
        expected,
        actual,
        "The OpenAPI spec changed. Review target/openapi.json and copy it to docs/openapi.json.");
  }

  @Test
  void swaggerUiAndItsAssetsLoad() throws Exception {
    HttpResponse<String> index = send("GET", "/swagger-ui/index.html", null);
    assertEquals(200, index.statusCode());
    assertTrue(index.body().contains("swagger-ui"));
    assertEquals(200, send("GET", "/swagger-ui/swagger-ui-bundle.js", null).statusCode());
    assertEquals(200, send("GET", "/swagger-ui/swagger-ui.css", null).statusCode());
    assertEquals(200, send("GET", "/v3/api-docs/swagger-config", null).statusCode());
    HttpResponse<String> entry = send("GET", "/swagger-ui.html", null);
    assertEquals(302, entry.statusCode());
    assertTrue(
        entry.headers().firstValue("location").orElse("").endsWith("/swagger-ui/index.html"));
  }

  @Test
  void contractStaysStrictWithDocsOn() throws Exception {
    HttpResponse<String> view =
        send(
            "POST",
            "/api/events",
            """
            {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"view"}
            """);
    assertEquals(204, view.statusCode());
    assertEquals(401, sendWithoutToken("GET", "/api/events/stats").statusCode());
    assertEquals(405, send("GET", "/api/events", null).statusCode());
    assertEquals(405, send("POST", "/v3/api-docs", "{}").statusCode());
    HttpResponse<String> unknown = send("GET", "/", null);
    assertEquals(404, unknown.statusCode());
    assertEquals("not found", unknown.body());
  }

  private HttpResponse<String> sendWithoutToken(String method, String path) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(base + path))
            .method(method, HttpRequest.BodyPublishers.noBody())
            .build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> send(String method, String path, String body) throws Exception {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path));
    request.header("Authorization", "Bearer " + jwts.token("event-writer"));
    if (body == null) {
      request.method(method, HttpRequest.BodyPublishers.noBody());
    } else {
      request.header("Content-Type", "application/json");
      request.method(method, HttpRequest.BodyPublishers.ofString(body));
    }
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
