package noventa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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

class EventServerTest {
  private static final String PAGE = "Noventa — Schengen days";
  private static final Pattern TS = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z$");

  @TempDir Path root;

  private Path dist;
  private Path outside;
  private Path dbPath;
  private EventStore store;
  private EventServer server;
  private int port;

  @BeforeEach
  void setUp() throws Exception {
    dist = root.resolve("dist");
    Files.createDirectories(dist);
    outside = root.resolve("secret.txt");
    Files.writeString(outside, "secret");
    dbPath = root.resolve("nested").resolve("events.sqlite");
    store = EventStore.open(dbPath);
    server = EventServer.start(store, dist, "127.0.0.1", 0);
    port = server.port();
  }

  @AfterEach
  void tearDown() throws Exception {
    if (server != null) {
      server.stop();
    }
    if (store != null) {
      store.close();
    }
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
    assertEquals("text/plain; charset=utf-8", response.headers.get("content-type"));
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
    Files.writeString(dist.resolve("index.html"), PAGE);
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
  void staticFilesSpaFallbackAndTraversal() throws Exception {
    Files.writeString(dist.resolve("index.html"), PAGE);
    Files.writeString(dist.resolve("app.js"), "console.log(1)\n");
    Files.write(dist.resolve("pic.bin"), new byte[] {0x00, 0x01});
    Files.createSymbolicLink(dist.resolve("leak.txt"), outside);

    Exchange home = exchange("GET", "/", null);
    assertEquals(200, home.status);
    assertEquals(PAGE, text(home.body));
    assertEquals("text/html; charset=utf-8", home.headers.get("content-type"));
    assertFalse(home.headers.containsKey("cache-control"));

    Exchange script = exchange("GET", "/app.js", null);
    assertEquals(200, script.status);
    assertEquals("console.log(1)\n", text(script.body));
    assertEquals("text/javascript; charset=utf-8", script.headers.get("content-type"));

    Exchange binary = exchange("GET", "/pic.bin", null);
    assertArrayEquals(new byte[] {0x00, 0x01}, binary.body);
    assertEquals("application/octet-stream", binary.headers.get("content-type"));

    Exchange missing = exchange("GET", "/missing", null);
    assertEquals(200, missing.status);
    assertEquals(PAGE, text(missing.body));

    for (String path : List.of("/../secret.txt", "/%2e%2e/secret.txt", "/leak.txt", "/%2e%2e%2fsecret.txt")) {
      Exchange blocked = exchange("GET", path, null);
      assertEquals(200, blocked.status, path);
      assertEquals(PAGE, text(blocked.body), path);
      assertFalse(text(blocked.body).contains("secret"), path);
    }
  }

  @Test
  void missingIndexIs404() throws Exception {
    Exchange response = exchange("GET", "/", null);
    assertEquals(404, response.status);
    assertEquals("build the client first", text(response.body));
    assertEquals("text/plain; charset=utf-8", response.headers.get("content-type"));
    assertEquals("no-store", response.headers.get("cache-control"));
  }

  @Test
  void failedInsertKeepsTheServerUp() throws Exception {
    Files.writeString(dist.resolve("index.html"), PAGE);
    store.close();
    Exchange response = postEvent(viewJson());
    assertEquals(500, response.status);
    assertEquals("could not record", text(response.body));
    Exchange page = exchange("GET", "/", null);
    assertEquals(200, page.status);
    assertEquals(PAGE, text(page.body));
  }

  @Test
  void contractChecksAgainstAStartedServer() throws Exception {
    Files.writeString(dist.resolve("index.html"), PAGE);
    Exchange page = exchange("GET", "/", null);
    assertEquals(200, page.status);
    assertTrue(page.body.length > 0);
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
    return exchange("POST", "/api/events", body.getBytes(StandardCharsets.UTF_8));
  }

  private Exchange exchange(String method, String path, byte[] body) throws Exception {
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(5000);
      OutputStream out = socket.getOutputStream();
      StringBuilder request = new StringBuilder();
      request.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
      request.append("Host: 127.0.0.1:").append(port).append("\r\n");
      request.append("Connection: close\r\n");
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
        headers.put(lines[i].substring(0, colon).trim().toLowerCase(), lines[i].substring(colon + 1).trim());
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
    try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath());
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
    try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath());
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

  private static String text(byte[] body) {
    return new String(body, StandardCharsets.UTF_8);
  }

  private record Exchange(int status, byte[] body, Map<String, String> headers) {}
}
