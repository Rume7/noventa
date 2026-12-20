package com.noventa.application;

import com.noventa.application.port.inbound.ReadEventStats;
import com.noventa.application.port.outbound.EventStore;

/** Aggregate counts straight from the store. */
public final class EventStatsService implements ReadEventStats {
  private final EventStore store;

  public EventStatsService(EventStore store) {
    this.store = store;
  }

  @Override
  public EventCounts counts() {
    return store.counts();
  }
}
