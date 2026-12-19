package noventa.application;

import noventa.application.port.inbound.RecordEvent;
import noventa.application.port.outbound.EventStore;
import noventa.domain.event.EventValidator;
import noventa.domain.event.EventValidator.Result;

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
