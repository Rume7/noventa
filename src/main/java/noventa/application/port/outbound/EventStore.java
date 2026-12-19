package noventa.application.port.outbound;

import noventa.domain.event.Event;

/** Append one accepted event. */
public interface EventStore {
  void insert(Event event);
}
