package com.noventa.adapter.web;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.noventa.NoventaApplication;
import com.noventa.TestJwts;
import com.noventa.adapter.persistence.SqliteEventStore;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EventServerIT {
  private static final Pattern TS =
      Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z$");

  @TempDir Path root;

  private Path dbPath;
  private SqliteEventStore store;
  private ConfigurableApplicationContext context;
  private int port;
  private TestJwts jwts;
  private String writerToken;

  @BeforeEach
  void setUp() throws Exception {
    jwts = new TestJwts();
    writerToken = jwts.token("event-writer");
    dbPath = root.resolve("nested").resolve("events.sqlite");
    SpringApplication app = new SpringApplication(NoventaApplication.class);
    app.setRegisterShutdownHook(false);
    List<String> args = new ArrayList<>(jwts.serverArgs());
    args.add("--server.port=0");
    args.add("--server.address=127.0.0.1");
    args.add("--noventa.events-db=" + dbPath.toAbsolutePath());
    context = app.run(args.toArray(String[]::new));
    store = context.getBean(SqliteEventStore.class);
    port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
  }

  @AfterEach
  void tearDown() throws Exception {
    if (context != null) {
      context.close();
    }
    jwts.close();
  }

  @Test
  void missingTokenIs401() throws Exception {
    Exchange response = exchange("POST", "/api/events", bytes(viewJson()), null);
    assertEquals(401, response.status);
    assertEquals("unauthorized", text(response.body));
    assertEquals("Bearer", response.headers.get("www-authenticate"));
    assertEquals("text/plain;charset=utf-8", contentType(response));
    assertEquals("no-store", response.headers.get("cache-control"));
    assertEquals(List.of(), rows());
  }

  @Test
  void invalidTokensAre401() throws Exception {
    Map<String, String> tokens = new LinkedHashMap<>();
    tokens.put("garbage", "not-a-jwt");
    tokens.put("expired", jwts.expiredToken("event-writer"));
    tokens.put(
        "issuer", jwts.tokenFromIssuer("https://elsewhere.test/realms/noventa", "event-writer"));
    tokens.put("audience", jwts.tokenForAudience("another-api", "event-writer"));
    tokens.put("signature", jwts.tokenSignedByAnotherKey("event-writer"));
    for (Map.Entry<String, String> token : tokens.entrySet()) {
      Exchange response = exchange("POST", "/api/events", bytes(viewJson()), token.getValue());
      assertEquals(401, response.status, token.getKey());
      assertEquals("unauthorized", text(response.body), token.getKey());
      assertTrue(
          response.headers.get("www-authenticate").startsWith("Bearer error=\"invalid_token\""),
          token.getKey());
    }
    assertEquals(List.of(), rows());
  }

  @Test
  void wrongRoleIs403() throws Exception {
    Exchange analyst =
        exchange("POST", "/api/events", bytes(viewJson()), jwts.token("analyst", "admin"));
    Exchange noRoles = exchange("POST", "/api/events", bytes(viewJson()), jwts.token());
    Exchange writerStats = exchange("GET", "/api/events/stats", null, writerToken);
    for (Exchange response : List.of(analyst, noRoles, writerStats)) {
      assertEquals(403, response.status);
      assertEquals("forbidden", text(response.body));
      assertTrue(response.headers.get("www-authenticate").contains("insufficient_scope"));
      assertEquals("no-store", response.headers.get("cache-control"));
    }
    assertEquals(List.of(), rows());
  }

  @Test
  void rejectedBodyIsDrainedSoTheConnectionStaysUsable() throws Exception {
    byte[] event = bytes(viewJson());
    String first =
        "POST /api/events HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\n"
            + "Content-Length: "
            + event.length
            + "\r\n\r\n";
    String second =
        "POST /api/events HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n"
            + "Authorization: Bearer "
            + writerToken
            + "\r\nContent-Type: application/json\r\nContent-Length: "
            + event.length
            + "\r\n\r\n";
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(5000);
      OutputStream out = socket.getOutputStream();
      out.write(first.getBytes(StandardCharsets.US_ASCII));
      out.write(event);
      out.write(second.getBytes(StandardCharsets.US_ASCII));
      out.write(event);
      out.flush();
      String raw = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
      int unauthorized = raw.indexOf("HTTP/1.1 401");
      int created = raw.indexOf("HTTP/1.1 204");
      assertTrue(unauthorized >= 0, raw);
      assertTrue(created > unauthorized, raw);
    }
    assertEquals(1, rows().size());
  }

  @Test
  void statsCountsEventsForAnalystsAndAdmins() throws Exception {
    assertEquals(204, postEvent(viewJson()).status);
    assertEquals(
        204,
        postEvent(
                """
                {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":"card_a","action":"click_out","click_id":"click-1234"}
                """)
            .status);
    for (String role : List.of("analyst", "admin")) {
      Exchange response = exchange("GET", "/api/events/stats", null, jwts.token(role));
      assertEquals(200, response.status, role);
      assertEquals("no-store", response.headers.get("cache-control"), role);
      JsonNode stats = JsonMapper.builder().build().readTree(text(response.body));
      assertEquals(2, stats.get("total").asLong());
      assertEquals(1, stats.get("by_action").get("view").asLong());
      assertEquals(1, stats.get("by_action").get("click_out").asLong());
      assertEquals(2, stats.get("by_party").get("family").asLong());
      assertEquals(2, stats.get("by_energy").get("done").asLong());
      assertEquals(2, stats.get("by_trigger").get("ask").asLong());
      assertEquals(
          List.of("by_action", "by_energy", "by_party", "by_trigger", "total"),
          stats.propertyNames().stream().sorted().toList());
    }
  }

  @Test
  void statsAllowsGetOnly() throws Exception {
    String analyst = jwts.token("analyst");
    Exchange post = exchange("POST", "/api/events/stats", bytes("{}"), analyst);
    Exchange delete = exchange("DELETE", "/api/events/stats", null, analyst);
    assertEquals(405, post.status);
    assertEquals("method not allowed", text(post.body));
    assertEquals(405, delete.status);
  }

  @Test
  void statsWithAClosedStoreIs500() throws Exception {
    store.close();
    Exchange response = exchange("GET", "/api/events/stats", null, jwts.token("analyst"));
    assertEquals(500, response.status);
    assertEquals("could not read", text(response.body));
    assertEquals("no-store", response.headers.get("cache-control"));
  }

  @Test
  void validViewInsertsOneRowAndReturns204() throws Exception {
    Exchange response = postEvent(viewJson());
    assertEquals(204, response.status);
    assertArrayEquals(new byte[0], response.body);
    List<Map<String, String>> rows = rows();
    assertEquals(1, rows.size());
    Map<String, String> row = rows.get(0);
    assertTrue(TS.matcher(row.get("ts")).matches());
    assertEquals("session-1234", row.get("session_id"));
    assertNull(row.get("click_id"));
    assertEquals("family", row.get("party"));
    assertEquals("done", row.get("energy"));
    assertEquals("ask", row.get("trigger"));
    assertEquals("place_a", row.get("place_id"));
    assertNull(row.get("alternative_id"));
    assertEquals("view", row.get("action"));
    assertEquals(
        List.of(
            "id",
            "ts",
            "session_id",
            "click_id",
            "party",
            "energy",
            "trigger",
            "place_id",
            "alternative_id",
            "action"),
        columns());
  }

  @Test
  void validClickOutStoresTheCardAndClickId() throws Exception {
    Exchange response =
        postEvent(
            """
            {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":"card_a","action":"click_out","click_id":"click-1234"}
            """);
    assertEquals(204, response.status);
    Map<String, String> row = rows().get(0);
    assertEquals("click_out", row.get("action"));
    assertEquals("card_a", row.get("alternative_id"));
    assertEquals("click-1234", row.get("click_id"));
  }

  @Test
  void unknownKeyIs400() throws Exception {
    Exchange response =
        postEvent(
            """
            {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"view","ip":"203.0.113.5"}
            """);
    assertEquals(400, response.status);
    assertEquals("unexpected fields: ip", text(response.body));
    assertEquals("text/plain;charset=utf-8", contentType(response));
    assertEquals("no-store", response.headers.get("cache-control"));
    assertEquals(List.of(), rows());
  }

  @Test
  void clickOutRulesAre400() throws Exception {
    Exchange missingCard =
        postEvent(
            """
            {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"click_out","click_id":"click-1234"}
            """);
    Exchange missingClick =
        postEvent(
            """
            {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":"card_a","action":"click_out"}
            """);
    Exchange viewWithClick =
        postEvent(
            """
            {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"view","click_id":"click-1234"}
            """);
    assertEquals(400, missingCard.status);
    assertEquals("click_out requires alternative_id", text(missingCard.body));
    assertEquals(400, missingClick.status);
    assertEquals("click_out requires click_id", text(missingClick.body));
    assertEquals(400, viewWithClick.status);
    assertEquals("view must not send click_id", text(viewWithClick.body));
    assertEquals(List.of(), rows());
  }

  @Test
  void invalidJsonIs400() throws Exception {
    Exchange response = postEvent("{");
    assertEquals(400, response.status);
    assertEquals("invalid json", text(response.body));
  }

  @Test
  void bodyCap() throws Exception {
    Exchange atCap = postEvent("x".repeat(2048));
    Exchange over = postEvent("x".repeat(2049));
    assertEquals(400, atCap.status);
    assertEquals("invalid json", text(atCap.body));
    assertEquals(413, over.status);
    assertEquals("body too large", text(over.body));
    assertEquals(List.of(), rows());
  }

  @Test
  void eventsPathAllowsPostOnly() throws Exception {
    Exchange get = exchange("GET", "/api/events", null);
    Exchange put = exchange("PUT", "/api/events", "{}".getBytes(StandardCharsets.UTF_8));
    Exchange delete = exchange("DELETE", "/api/events", null);
    Exchange other = exchange("POST", "/", "{}".getBytes(StandardCharsets.UTF_8));
    assertEquals(405, get.status);
    assertEquals("method not allowed", text(get.body));
    assertEquals(405, put.status);
    assertEquals("method not allowed", text(put.body));
    assertEquals(405, delete.status);
    assertEquals(405, other.status);
    assertEquals("method not allowed", text(other.body));
  }

  @Test
  void unknownGetIs404() throws Exception {
    Exchange response = exchange("GET", "/", null);
    assertEquals(404, response.status);
    assertEquals("not found", text(response.body));
    assertEquals("text/plain;charset=utf-8", contentType(response));
    assertEquals("no-store", response.headers.get("cache-control"));
  }

  @Test
  void apiDocsAreOffByDefault() throws Exception {
    for (String path :
        List.of(
            "/v3/api-docs",
            "/v3/api-docs/swagger-config",
            "/swagger-ui.html",
            "/swagger-ui/index.html")) {
      Exchange response = exchange("GET", path, null);
      assertEquals(404, response.status, path);
      assertEquals("not found", text(response.body), path);
    }
  }

  @Test
  void failedInsertKeepsTheServerUp() throws Exception {
    store.close();
    Exchange response = postEvent(viewJson());
    assertEquals(500, response.status);
    assertEquals("could not record", text(response.body));
    Exchange allowed = exchange("GET", "/api/events", null);
    assertEquals(405, allowed.status);
    assertEquals("method not allowed", text(allowed.body));
  }

  @Test
  void contractChecksAgainstAStartedServer() throws Exception {
    Exchange getEvents = exchange("GET", "/api/events", null);
    assertEquals(405, getEvents.status);
    Exchange view = postEvent(viewJson());
    assertEquals(204, view.status);
    Exchange unknown =
        postEvent(
            """
            {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"view","ip":"203.0.113.5"}
            """);
    assertEquals(400, unknown.status);
  }

  private Exchange postEvent(String body) throws Exception {
    return exchange("POST", "/api/events", bytes(body));
  }

  private Exchange exchange(String method, String path, byte[] body) throws Exception {
    return exchange(method, path, body, writerToken);
  }

  private Exchange exchange(String method, String path, byte[] body, String token)
      throws Exception {
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(5000);
      OutputStream out = socket.getOutputStream();
      StringBuilder request = new StringBuilder();
      request.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
      request.append("Host: 127.0.0.1:").append(port).append("\r\n");
      request.append("Connection: close\r\n");
      if (token != null) {
        request.append("Authorization: Bearer ").append(token).append("\r\n");
      }
      if (body != null) {
        request.append("Content-Type: application/json\r\n");
        request.append("Content-Length: ").append(body.length).append("\r\n");
      }
      request.append("\r\n");
      out.write(request.toString().getBytes(StandardCharsets.US_ASCII));
      if (body != null) {
        out.write(body);
      }
      out.flush();
      return readResponse(socket.getInputStream());
    }
  }

  private static Exchange readResponse(InputStream in) throws Exception {
    ByteArrayOutputStream raw = new ByteArrayOutputStream();
    in.transferTo(raw);
    byte[] bytes = raw.toByteArray();
    int split = indexOf(bytes, new byte[] {'\r', '\n', '\r', '\n'});
    if (split < 0) {
      throw new IllegalStateException("no header terminator");
    }
    String headerText = new String(bytes, 0, split, StandardCharsets.ISO_8859_1);
    String[] lines = headerText.split("\r\n");
    String[] statusParts = lines[0].split(" ");
    int status = Integer.parseInt(statusParts[1]);
    Map<String, String> headers = new LinkedHashMap<>();
    for (int i = 1; i < lines.length; i++) {
      int colon = lines[i].indexOf(':');
      if (colon > 0) {
        headers.put(
            lines[i].substring(0, colon).trim().toLowerCase(),
            lines[i].substring(colon + 1).trim());
      }
    }
    byte[] body = new byte[bytes.length - split - 4];
    System.arraycopy(bytes, split + 4, body, 0, body.length);
    if (headers.containsKey("content-length")) {
      int length = Integer.parseInt(headers.get("content-length"));
      if (body.length > length) {
        byte[] clipped = new byte[length];
        System.arraycopy(body, 0, clipped, 0, length);
        body = clipped;
      }
    }
    return new Exchange(status, body, headers);
  }

  private static int indexOf(byte[] haystack, byte[] needle) {
    outer:
    for (int i = 0; i <= haystack.length - needle.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (haystack[i + j] != needle[j]) {
          continue outer;
        }
      }
      return i;
    }
    return -1;
  }

  private List<Map<String, String>> rows() throws Exception {
    try (Connection connection =
            DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath());
        Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery("select * from events order by id")) {
      List<Map<String, String>> rows = new ArrayList<>();
      ResultSetMetaData meta = result.getMetaData();
      while (result.next()) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
          row.put(meta.getColumnName(i), result.getString(i));
        }
        rows.add(row);
      }
      return rows;
    }
  }

  private List<String> columns() throws Exception {
    try (Connection connection =
            DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath());
        Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery("pragma table_info(events)")) {
      List<String> names = new ArrayList<>();
      while (result.next()) {
        names.add(result.getString("name"));
      }
      return names;
    }
  }

  private static String viewJson() {
    return """
    {"session_id":"session-1234","party":"family","energy":"done","trigger":"ask","place_id":"place_a","alternative_id":null,"action":"view"}
    """;
  }

  private static byte[] bytes(String body) {
    return body.getBytes(StandardCharsets.UTF_8);
  }

  private static String text(byte[] body) {
    return new String(body, StandardCharsets.UTF_8);
  }

  private static String contentType(Exchange response) {
    String value = response.headers.get("content-type");
    return value == null ? null : value.replace(" ", "");
  }

  private record Exchange(int status, byte[] body, Map<String, String> headers) {}
}
