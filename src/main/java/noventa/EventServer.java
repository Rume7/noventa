package noventa;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.Executors;

/** Serve dist/ and POST /api/events. */
public final class EventServer {
  static final String HOST = "0.0.0.0";
  static final int MAX_BODY = 2048;
  private static final Map<String, String> TYPES =
      Map.of(
          ".html", "text/html; charset=utf-8",
          ".js", "text/javascript; charset=utf-8",
          ".css", "text/css; charset=utf-8",
          ".json", "application/json; charset=utf-8",
          ".svg", "image/svg+xml",
          ".webmanifest", "application/manifest+json");

  private final HttpServer http;
  private final EventStore store;
  private final Path dist;

  private EventServer(HttpServer http, EventStore store, Path dist) {
    this.http = http;
    this.store = store;
    this.dist = dist;
  }

  public static EventServer start(EventStore store, Path dist, String host, int port) throws IOException {
    HttpServer http = HttpServer.create(new InetSocketAddress(host, port), 0);
    EventServer server = new EventServer(http, store, dist);
    http.createContext("/", server::handle);
    http.setExecutor(Executors.newCachedThreadPool());
    http.start();
    return server;
  }

  public int port() {
    return http.getAddress().getPort();
  }

  public void stop() {
    http.stop(0);
  }

  public void await() throws InterruptedException {
    Thread.currentThread().join();
  }

  private void handle(HttpExchange exchange) throws IOException {
    try {
      route(exchange);
    } catch (Exception error) {
      sendPlain(exchange, 500, "server error");
    } finally {
      exchange.close();
    }
  }

  private void route(HttpExchange exchange) throws IOException {
    URI uri = exchange.getRequestURI();
    String path = uri.getRawPath();
    if (path == null || path.isEmpty()) {
      path = "/";
    }
    String method = exchange.getRequestMethod();
    if (path.equals("/api/events") && method.equals("POST")) {
      handleEvent(exchange);
      return;
    }
    discardBody(exchange);
    if (path.equals("/api/events") || !method.equals("GET")) {
      sendPlain(exchange, 405, "method not allowed");
      return;
    }
    serveStatic(exchange, path);
  }

  private void handleEvent(HttpExchange exchange) throws IOException {
    byte[] body = readBody(exchange);
    if (body == null) {
      return;
    }
    Object parsed;
    try {
      String text =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(java.nio.ByteBuffer.wrap(body))
              .toString();
      parsed = Json.parse(text);
    } catch (CharacterCodingException | Json.JsonException error) {
      sendPlain(exchange, 400, "invalid json");
      return;
    }
    EventValidator.Result result = EventValidator.validate(parsed);
    if (!result.ok()) {
      sendPlain(exchange, 400, result.error());
      return;
    }
    try {
      store.insert(result.row());
    } catch (SQLException error) {
      sendPlain(exchange, 500, "could not record");
      return;
    }
    sendEmpty(exchange, 204);
  }

  private byte[] readBody(HttpExchange exchange) throws IOException {
    Headers headers = exchange.getRequestHeaders();
    if (headers.getFirst("Transfer-Encoding") != null) {
      drainAndClose(exchange);
      sendPlain(exchange, 413, "body too large");
      return null;
    }
    String rawLength = headers.getFirst("Content-Length");
    if (rawLength == null) {
      return new byte[0];
    }
    int length;
    try {
      length = Integer.parseInt(rawLength);
    } catch (NumberFormatException error) {
      sendPlain(exchange, 400, "invalid json");
      return null;
    }
    if (length < 0) {
      sendPlain(exchange, 400, "invalid json");
      return null;
    }
    if (length > MAX_BODY) {
      if (length <= 65536) {
        drain(exchange.getRequestBody(), length);
      } else {
        drainAndClose(exchange);
      }
      sendPlain(exchange, 413, "body too large");
      return null;
    }
    return readExactly(exchange.getRequestBody(), length);
  }

  private void discardBody(HttpExchange exchange) throws IOException {
    Headers headers = exchange.getRequestHeaders();
    if (headers.getFirst("Transfer-Encoding") != null) {
      drainAndClose(exchange);
      return;
    }
    String rawLength = headers.getFirst("Content-Length");
    if (rawLength == null) {
      return;
    }
    int length;
    try {
      length = Integer.parseInt(rawLength);
    } catch (NumberFormatException error) {
      drainAndClose(exchange);
      return;
    }
    if (length < 0 || length > 65536) {
      drainAndClose(exchange);
      return;
    }
    if (length > 0) {
      drain(exchange.getRequestBody(), length);
    }
  }

  private void serveStatic(HttpExchange exchange, String urlPath) throws IOException {
    Path resolved = StaticFiles.resolveInside(dist, urlPath);
    Path file = resolved != null && Files.isRegularFile(resolved) ? resolved : null;
    if (file == null) {
      file = StaticFiles.resolveInside(dist, "/index.html");
    }
    if (file == null || !Files.isRegularFile(file)) {
      sendPlain(exchange, 404, "build the client first");
      return;
    }
    byte[] payload;
    try {
      payload = Files.readAllBytes(file);
    } catch (IOException error) {
      sendPlain(exchange, 404, "build the client first");
      return;
    }
    String name = file.getFileName().toString();
    int dot = name.lastIndexOf('.');
    String suffix = dot >= 0 ? name.substring(dot) : "";
    String type = TYPES.getOrDefault(suffix, "application/octet-stream");
    sendBytes(exchange, 200, type, payload, true);
  }

  private static void sendPlain(HttpExchange exchange, int status, String body) throws IOException {
    sendBytes(exchange, status, "text/plain; charset=utf-8", body.getBytes(StandardCharsets.UTF_8), false);
  }

  private static void sendEmpty(HttpExchange exchange, int status) throws IOException {
    sendBytes(exchange, status, null, new byte[0], true);
  }

  private static void sendBytes(
      HttpExchange exchange, int status, String contentType, byte[] payload, boolean store)
      throws IOException {
    Headers headers = exchange.getResponseHeaders();
    if (contentType != null) {
      headers.set("Content-Type", contentType);
    }
    if (!store) {
      headers.set("Cache-Control", "no-store");
    }
    exchange.sendResponseHeaders(status, payload.length == 0 ? -1 : payload.length);
    if (payload.length > 0) {
      try (OutputStream out = exchange.getResponseBody()) {
        out.write(payload);
      }
    }
  }

  private static byte[] readExactly(InputStream in, int length) throws IOException {
    byte[] body = in.readNBytes(length);
    if (body.length != length) {
      throw new IOException("short body");
    }
    return body;
  }

  private static void drain(InputStream in, int length) throws IOException {
    in.readNBytes(length);
  }

  private static void drainAndClose(HttpExchange exchange) {
    try {
      exchange.getRequestBody().close();
    } catch (IOException ignored) {
      // The client already dropped the body.
    }
  }
}
