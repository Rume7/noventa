package noventa.application.port.inbound;

import noventa.domain.event.EventValidator;

/** Record one event body. Invalid bodies are rejected; valid ones are stored. */
public interface RecordEvent {
  EventValidator.Result record(Object body);
}
