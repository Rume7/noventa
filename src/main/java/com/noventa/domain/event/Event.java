package com.noventa.domain.event;

/** One accepted event, ready to store. */
public record Event(
    String sessionId,
    String clickId,
    String party,
    String energy,
    String trigger,
    String placeId,
    String alternativeId,
    String action) {}
