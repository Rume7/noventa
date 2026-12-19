package com.noventa.application;

import com.noventa.application.port.inbound.RecordEvent;
import com.noventa.application.port.outbound.EventStore;
import com.noventa.domain.event.EventValidator.Result;
import com.noventa.domain.event.EventValidator;

/** Validate one event, then append it when the body is accepted. */
public final class RecordEventService implements RecordEvent {
  private final EventStore store;

  public RecordEventService(EventStore store) {
    this.store = store;
  }

  @Override
  public Result record(Object body) {
    Result result = EventValidator.validate(body);
    if (result.ok()) {
      store.insert(result.event());
    }
    return result;
  }
}
