package com.noventa.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class WebMetricsTest {
  @Test
  void everyValidatorMessageMapsToAFixedReason() {
    assertEquals(WebMetrics.NOT_OBJECT, WebMetrics.reason("body must be an object"));
    assertEquals(WebMetrics.UNKNOWN_FIELDS, WebMetrics.reason("unexpected fields: ip, ua"));
    for (String field :
        new String[] {
          "session_id",
          "party",
          "energy",
          "trigger",
          "place_id",
          "action",
          "alternative_id",
          "click_id"
        }) {
      assertEquals(WebMetrics.INVALID_FIELD, WebMetrics.reason(field + " is invalid"), field);
    }
    assertEquals(WebMetrics.ACTION_RULE, WebMetrics.reason("click_out requires alternative_id"));
    assertEquals(WebMetrics.ACTION_RULE, WebMetrics.reason("click_out requires click_id"));
    assertEquals(WebMetrics.ACTION_RULE, WebMetrics.reason("view must not send click_id"));
  }
}
