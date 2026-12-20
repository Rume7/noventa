package com.noventa.application.port.inbound;

import com.noventa.application.EventCounts;

/** Read aggregate counts over the event log. */
public interface ReadEventStats {
  EventCounts counts();
}
