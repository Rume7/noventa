package com.noventa.adapter.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.noventa.application.EventCounts;
import com.noventa.application.StoreException;
import com.noventa.application.port.inbound.ReadEventStats;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/events/stats returns aggregate counts for analysts and admins. */
@RestController
@Tag(name = "stats", description = "Aggregate counts for analysts and admins.")
public class EventStatsController {
  private final ReadEventStats readEventStats;

  public EventStatsController(ReadEventStats readEventStats) {
    this.readEventStats = readEventStats;
  }

  @GetMapping(value = "/api/events/stats", produces = "application/json")
  @Operation(
      summary = "Count events",
      description =
          "Totals by action, party, energy, and trigger. Never returns rows, session ids, click"
              + " ids, or place ids. Requires the analyst or admin role.",
      security = @SecurityRequirement(name = ApiDocsConfig.BEARER))
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Current counts.",
        content =
            @Content(
                mediaType = "application/json",
                schema = @Schema(implementation = EventStats.class))),
    @ApiResponse(
        responseCode = "401",
        description = "`unauthorized`: no token, or an invalid or expired token.",
        content = @Content(mediaType = "text/plain", schema = @Schema(type = "string"))),
    @ApiResponse(
        responseCode = "403",
        description = "`forbidden`: the token has neither the analyst nor the admin role.",
        content = @Content(mediaType = "text/plain", schema = @Schema(type = "string"))),
    @ApiResponse(
        responseCode = "500",
        description = "`could not read`, or `server error`.",
        content = @Content(mediaType = "text/plain", schema = @Schema(type = "string")))
  })
  public EventStats stats(@Parameter(hidden = true) HttpServletResponse response)
      throws IOException {
    EventCounts counts;
    try {
      counts = readEventStats.counts();
    } catch (StoreException error) {
      HttpResponses.plain(response, 500, "could not read");
      return null;
    }
    response.setHeader("Cache-Control", "no-store");
    return EventStats.of(counts);
  }

  @Schema(name = "EventStats", description = "Aggregate event counts.")
  record EventStats(
      @JsonProperty("total") long total,
      @JsonProperty("by_action") Map<String, Long> byAction,
      @JsonProperty("by_party") Map<String, Long> byParty,
      @JsonProperty("by_energy") Map<String, Long> byEnergy,
      @JsonProperty("by_trigger") Map<String, Long> byTrigger) {
    static EventStats of(EventCounts counts) {
      return new EventStats(
          counts.total(),
          counts.byAction(),
          counts.byParty(),
          counts.byEnergy(),
          counts.byTrigger());
    }
  }
}
