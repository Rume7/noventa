package noventa;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Accept one event object, or return the first reason it cannot be stored. */
public final class EventValidator {
  private static final Set<String> PARTIES = Set.of("solo", "couple", "family");
  private static final Set<String> ENERGIES = Set.of("high", "steady", "done");
  private static final Set<String> TRIGGERS = Set.of("ask", "heat", "rain", "nearby");
  private static final Set<String> ACTIONS = Set.of("view", "click_out");
  private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_-]{8,64}");
  private static final Pattern PLACE = Pattern.compile("[a-z0-9_]+");
  private static final List<String> KEYS =
      List.of(
          "session_id",
          "click_id",
          "party",
          "energy",
          "trigger",
          "place_id",
          "alternative_id",
          "action");

  private EventValidator() {}

  public static Result validate(Object body) {
    if (!(body instanceof Map<?, ?> raw)) {
      return Result.fail("body must be an object");
    }
    @SuppressWarnings("unchecked")
    Map<String, Object> object = (Map<String, Object>) raw;

    List<String> unexpected = new ArrayList<>();
    for (String key : object.keySet()) {
      if (!KEYS.contains(key)) {
        unexpected.add(key);
      }
    }
    if (!unexpected.isEmpty()) {
      return Result.fail("unexpected fields: " + String.join(", ", unexpected));
    }

    Object sessionRaw = object.get("session_id");
    if (!(sessionRaw instanceof String sessionId) || !ID.matcher(sessionId).matches()) {
      return Result.fail("session_id is invalid");
    }

    Object partyRaw = object.get("party");
    if (!(partyRaw instanceof String party) || !PARTIES.contains(party)) {
      return Result.fail("party is invalid");
    }

    Object energyRaw = object.get("energy");
    if (!(energyRaw instanceof String energy) || !ENERGIES.contains(energy)) {
      return Result.fail("energy is invalid");
    }

    Object triggerRaw = object.get("trigger");
    if (!(triggerRaw instanceof String trigger) || !TRIGGERS.contains(trigger)) {
      return Result.fail("trigger is invalid");
    }

    Object placeRaw = object.get("place_id");
    if (!(placeRaw instanceof String placeId) || !PLACE.matcher(placeId).matches()) {
      return Result.fail("place_id is invalid");
    }

    Object actionRaw = object.get("action");
    if (!(actionRaw instanceof String action) || !ACTIONS.contains(action)) {
      return Result.fail("action is invalid");
    }

    if (!object.containsKey("alternative_id")) {
      return Result.fail("alternative_id is invalid");
    }
    Object alternativeRaw = object.get("alternative_id");
    String alternative;
    if (alternativeRaw == null) {
      alternative = null;
    } else if (alternativeRaw instanceof String value && PLACE.matcher(value).matches()) {
      alternative = value;
    } else {
      return Result.fail("alternative_id is invalid");
    }
    if (action.equals("click_out") && alternative == null) {
      return Result.fail("click_out requires alternative_id");
    }

    String click;
    if (!object.containsKey("click_id") || object.get("click_id") == null) {
      click = null;
    } else {
      Object clickRaw = object.get("click_id");
      if (clickRaw instanceof String value && ID.matcher(value).matches()) {
        click = value;
      } else {
        return Result.fail("click_id is invalid");
      }
    }
    if (action.equals("click_out") && click == null) {
      return Result.fail("click_out requires click_id");
    }
    if (action.equals("view") && click != null) {
      return Result.fail("view must not send click_id");
    }

    return Result.ok(new EventRow(sessionId, click, party, energy, trigger, placeId, alternative, action));
  }

  public record EventRow(
      String sessionId,
      String clickId,
      String party,
      String energy,
      String trigger,
      String placeId,
      String alternativeId,
      String action) {}

  public record Result(boolean ok, EventRow row, String error) {
    static Result ok(EventRow row) {
      return new Result(true, row, null);
    }

    static Result fail(String error) {
      return new Result(false, null, error);
    }
  }
}
