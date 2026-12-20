package com.noventa.adapter.web;

import com.noventa.domain.event.Event;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Business and auth counters. Labels come from closed sets only (action, trigger, reason, status);
 * session, click, and place ids never become labels.
 */
@Component
class WebMetrics {
  static final String JSON = "json";
  static final String NOT_OBJECT = "not_object";
  static final String UNKNOWN_FIELDS = "unknown_fields";
  static final String INVALID_FIELD = "invalid_field";
  static final String ACTION_RULE = "action_rule";
  static final String TOO_LARGE = "too_large";

  private final MeterRegistry registry;

  WebMetrics(MeterRegistry registry) {
    this.registry = registry;
  }

  void stored(Event event) {
    Counter.builder("noventa.events.stored")
        .description("Events appended to the log")
        .tag("action", event.action())
        .tag("trigger", event.trigger())
        .register(registry)
        .increment();
  }

  void rejected(String reason) {
    Counter.builder("noventa.events.rejected")
        .description("Event bodies refused with 400 or 413")
        .tag("reason", reason)
        .register(registry)
        .increment();
  }

  void authFailure(int status) {
    Counter.builder("noventa.auth.failures")
        .description("Requests refused by authentication (401) or authorization (403)")
        .tag("status", Integer.toString(status))
        .register(registry)
        .increment();
  }

  /** Map a validator message to its category; the message itself may name caller-sent keys. */
  static String reason(String message) {
    if (message.equals("body must be an object")) {
      return NOT_OBJECT;
    }
    if (message.startsWith("unexpected fields: ")) {
      return UNKNOWN_FIELDS;
    }
    if (message.endsWith(" is invalid")) {
      return INVALID_FIELD;
    }
    return ACTION_RULE;
  }
}
