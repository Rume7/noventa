package com.noventa.domain.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EventValidatorTest {
  private static Map<String, Object> view() {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("session_id", "session-1234");
    body.put("party", "family");
    body.put("energy", "done");
    body.put("trigger", "ask");
    body.put("place_id", "place_a");
    body.put("alternative_id", null);
    body.put("action", "view");
    return body;
  }

  @Test
  void acceptsAPivotView() {
    EventValidator.Result result = EventValidator.validate(view());
    assertTrue(result.ok());
    assertNull(result.event().clickId());
    assertNull(result.event().alternativeId());
    assertEquals("view", result.event().action());
  }

  @Test
  void acceptsAClickWithAClickIdAndAnAlternative() {
    Map<String, Object> body = view();
    body.put("action", "click_out");
    body.put("alternative_id", "card_a");
    body.put("click_id", "click-1234");
    EventValidator.Result result = EventValidator.validate(body);
    assertTrue(result.ok());
  }

  @Test
  void rejectsAClickThatDoesNotNameTheCard() {
    Map<String, Object> body = view();
    body.put("action", "click_out");
    body.put("click_id", "click-1234");
    EventValidator.Result result = EventValidator.validate(body);
    assertFalse(result.ok());
    assertEquals("click_out requires alternative_id", result.error());
  }

  @Test
  void rejectsFieldsTheTableDoesNotStore() {
    Map<String, Object> body = view();
    body.put("ip", "203.0.113.5");
    EventValidator.Result result = EventValidator.validate(body);
    assertFalse(result.ok());
    assertTrue(result.error().contains("ip"));
    assertEquals("unexpected fields: ip", result.error());
  }

  @Test
  void rejectsAnUnknownAction() {
    Map<String, Object> body = view();
    body.put("action", "purchase");
    EventValidator.Result result = EventValidator.validate(body);
    assertFalse(result.ok());
    assertEquals("action is invalid", result.error());
  }

  @Test
  void clickOutRequiresClickId() {
    Map<String, Object> body = view();
    body.put("action", "click_out");
    body.put("alternative_id", "card_a");
    EventValidator.Result result = EventValidator.validate(body);
    assertFalse(result.ok());
    assertEquals("click_out requires click_id", result.error());
  }

  @Test
  void viewMustNotSendClickId() {
    Map<String, Object> body = view();
    body.put("click_id", "click-1234");
    EventValidator.Result result = EventValidator.validate(body);
    assertFalse(result.ok());
    assertEquals("view must not send click_id", result.error());
  }

  @Test
  void rejectsBadEnumsAndIds() {
    assertInvalid(with("session_id", "short"), "session_id is invalid");
    assertInvalid(with("session_id", "a".repeat(65)), "session_id is invalid");
    assertInvalid(with("party", "group"), "party is invalid");
    assertInvalid(with("energy", "wired"), "energy is invalid");
    assertInvalid(with("trigger", "bored"), "trigger is invalid");
    assertInvalid(with("place_id", "PlaceA"), "place_id is invalid");
    assertInvalid(with("place_id", "place-a"), "place_id is invalid");

    Map<String, Object> badAlternative = view();
    badAlternative.put("action", "click_out");
    badAlternative.put("alternative_id", "CardA");
    badAlternative.put("click_id", "click-1234");
    assertInvalid(badAlternative, "alternative_id is invalid");

    assertInvalid(with("click_id", "bad id!"), "click_id is invalid");
    assertInvalid(List.of(), "body must be an object");
    assertInvalid(null, "body must be an object");
  }

  @Test
  void acceptsIdBoundaries() {
    EventValidator.Result shortId = EventValidator.validate(with("session_id", "a".repeat(8)));
    Map<String, Object> longId = with("session_id", "a".repeat(64));
    longId.put("place_id", "a");
    EventValidator.Result longResult = EventValidator.validate(longId);
    assertTrue(shortId.ok());
    assertTrue(longResult.ok());
  }

  private static Map<String, Object> with(String key, Object value) {
    Map<String, Object> body = view();
    body.put(key, value);
    return body;
  }

  private static void assertInvalid(Object body, String error) {
    EventValidator.Result result = EventValidator.validate(body);
    assertFalse(result.ok());
    assertEquals(error, result.error());
  }
}
