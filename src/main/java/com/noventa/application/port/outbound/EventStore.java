package com.noventa.application.port.outbound;

import com.noventa.application.EventCounts;
import com.noventa.domain.event.Event;

/** Append accepted events and count them. */
public interface EventStore {
  void insert(Event event);

  EventCounts counts();
}
