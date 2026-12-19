package com.noventa;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Boot the event server. PORT or 4173, EVENTS_DB or data/events.sqlite. */
@SpringBootApplication
public class NoventaApplication {
  public static void main(String[] args) {
    parsePort(envOr("PORT", "4173"));
    SpringApplication.run(NoventaApplication.class, args);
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
