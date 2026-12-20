package com.noventa.application;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/** Aggregate event counts. Never contains session, click, or place ids. */
public record EventCounts(
    long total,
    Map<String, Long> byAction,
    Map<String, Long> byParty,
    Map<String, Long> byEnergy,
    Map<String, Long> byTrigger) {
  public EventCounts {
    byAction = sorted(byAction);
    byParty = sorted(byParty);
    byEnergy = sorted(byEnergy);
    byTrigger = sorted(byTrigger);
  }

  private static Map<String, Long> sorted(Map<String, Long> counts) {
    return Collections.unmodifiableMap(new TreeMap<>(counts));
  }
}
