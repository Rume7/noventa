package noventa;

import java.nio.file.Path;

/** Boot the event server. PORT or 4173, EVENTS_DB or data/events.sqlite. */
public final class Main {
  private Main() {}

  public static void main(String[] args) throws Exception {
    int port = parsePort(envOr("PORT", "4173"));
    Path dbPath = Path.of(envOr("EVENTS_DB", Path.of("data", "events.sqlite").toString()));
    Path dist = Path.of("dist");
    EventStore store = EventStore.open(dbPath);
    EventServer server = EventServer.start(store, dist, EventServer.HOST, port);
    System.out.println("Noventa listening on " + EventServer.HOST + ":" + server.port());
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  server.stop();
                  try {
                    store.close();
                  } catch (Exception ignored) {
                    // Process is exiting.
                  }
                }));
    server.await();
  }

  static int parsePort(String raw) {
    int port;
    try {
      port = Integer.parseInt(raw);
    } catch (NumberFormatException error) {
      System.err.println("PORT must be an integer, got " + quote(raw));
      System.exit(1);
      return 0;
    }
    if (port < 0 || port > 65535) {
      System.err.println("PORT must be an integer, got " + quote(raw));
      System.exit(1);
    }
    return port;
  }

  private static String envOr(String name, String fallback) {
    String value = System.getenv(name);
    return value == null || value.isEmpty() ? fallback : value;
  }

  private static String quote(String raw) {
    return "'" + raw + "'";
  }
}
