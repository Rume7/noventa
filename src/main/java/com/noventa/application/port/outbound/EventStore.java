package com.noventa.application.port.outbound;

import com.noventa.domain.event.Event;

/** Append one accepted event. */
public interface EventStore {
  void insert(Event event);
}
