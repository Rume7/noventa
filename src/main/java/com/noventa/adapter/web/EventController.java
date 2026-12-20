package com.noventa.adapter.web;

import com.noventa.application.StoreException;
import com.noventa.application.port.inbound.RecordEvent;
import com.noventa.domain.event.EventValidator;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** POST /api/events writes one validated row. */
@RestController
@Tag(name = "events", description = "Record suggestion events.")
public class EventController {
  static final int MAX_BODY = 2048;

  private final RecordEvent recordEvent;
  private final WebMetrics metrics;

  EventController(RecordEvent recordEvent, WebMetrics metrics) {
    this.recordEvent = recordEvent;
    this.metrics = metrics;
  }

  @PostMapping("/api/events")
  @Operation(
      summary = "Record one event",
      description =
          "Validates one JSON object (UTF-8, at most 2048 bytes, Content-Length required) and"
              + " appends one row with a UTC timestamp. Not idempotent. Requires the event-writer"
              + " role. Nothing about the caller is stored.",
      security = @SecurityRequirement(name = ApiDocsConfig.BEARER))
  @io.swagger.v3.oas.annotations.parameters.RequestBody(
      required = true,
      content =
          @Content(
              mediaType = "application/json",
              schema = @Schema(implementation = EventRequest.class),
              examples = {
                @ExampleObject(
                    name = "view",
                    summary = "A suggestion was shown",
                    description = "alternative_id is null and click_id is left out.",
                    value =
                        """
                        {"session_id":"session-1234","party":"family","energy":"done",\
                        "trigger":"ask","place_id":"place_a","alternative_id":null,\
                        "action":"view"}\
                        """),
                @ExampleObject(
                    name = "click_out",
                    summary = "The visitor followed the suggestion",
                    description = "click_out needs a non-null alternative_id and a click_id.",
                    value =
                        """
                        {"session_id":"session-1234","party":"family","energy":"done",\
                        "trigger":"heat","place_id":"place_a","alternative_id":"card_a",\
                        "action":"click_out","click_id":"click-1234"}\
                        """)
              }))
  @ApiResponses({
    @ApiResponse(responseCode = "204", description = "The event was stored."),
    @ApiResponse(
        responseCode = "400",
        description =
            "`invalid json`, `body must be an object`, `unexpected fields: <keys>`,"
                + " `<field> is invalid`, or a click_out / view rule.",
        content = @Content(mediaType = "text/plain", schema = @Schema(type = "string"))),
    @ApiResponse(
        responseCode = "401",
        description = "`unauthorized`: no token, or an invalid or expired token.",
        content = @Content(mediaType = "text/plain", schema = @Schema(type = "string"))),
    @ApiResponse(
        responseCode = "403",
        description = "`forbidden`: the token does not have the event-writer role.",
        content = @Content(mediaType = "text/plain", schema = @Schema(type = "string"))),
    @ApiResponse(
        responseCode = "413",
        description = "`body too large`: Content-Length over 2048, or a chunked body.",
        content = @Content(mediaType = "text/plain", schema = @Schema(type = "string"))),
    @ApiResponse(
        responseCode = "500",
        description = "`could not record`, or `server error`.",
        content = @Content(mediaType = "text/plain", schema = @Schema(type = "string")))
  })
  public void handleEvent(
      @Parameter(hidden = true) HttpServletRequest request,
      @Parameter(hidden = true) HttpServletResponse response)
      throws IOException {
    byte[] body = readBody(request, response);
    if (body == null) {
      return;
    }
    Object parsed;
    try {
      String text =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(java.nio.ByteBuffer.wrap(body))
              .toString();
      parsed = Json.parse(text);
    } catch (CharacterCodingException | Json.JsonException error) {
      metrics.rejected(WebMetrics.JSON);
      HttpResponses.plain(response, 400, "invalid json");
      return;
    }
    EventValidator.Result result;
    try {
      result = recordEvent.record(parsed);
    } catch (StoreException error) {
      HttpResponses.plain(response, 500, "could not record");
      return;
    }
    if (!result.ok()) {
      metrics.rejected(WebMetrics.reason(result.error()));
      HttpResponses.plain(response, 400, result.error());
      return;
    }
    metrics.stored(result.event());
    HttpResponses.empty(response, 204);
  }

  private byte[] readBody(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    if (request.getHeader("Transfer-Encoding") != null) {
      drainAndClose(request);
      metrics.rejected(WebMetrics.TOO_LARGE);
      HttpResponses.plain(response, 413, "body too large");
      return null;
    }
    String rawLength = request.getHeader("Content-Length");
    if (rawLength == null) {
      return new byte[0];
    }
    int length;
    try {
      length = Integer.parseInt(rawLength);
    } catch (NumberFormatException error) {
      metrics.rejected(WebMetrics.JSON);
      HttpResponses.plain(response, 400, "invalid json");
      return null;
    }
    if (length < 0) {
      metrics.rejected(WebMetrics.JSON);
      HttpResponses.plain(response, 400, "invalid json");
      return null;
    }
    if (length > MAX_BODY) {
      if (length <= 65536) {
        drain(request.getInputStream(), length);
      } else {
        drainAndClose(request);
      }
      metrics.rejected(WebMetrics.TOO_LARGE);
      HttpResponses.plain(response, 413, "body too large");
      return null;
    }
    return readExactly(request.getInputStream(), length);
  }

  private static byte[] readExactly(InputStream in, int length) throws IOException {
    byte[] body = in.readNBytes(length);
    if (body.length != length) {
      throw new IOException("short body");
    }
    return body;
  }

  private static void drain(InputStream in, int length) throws IOException {
    in.readNBytes(length);
  }

  private static void drainAndClose(HttpServletRequest request) {
    try {
      request.getInputStream().close();
    } catch (IOException ignored) {
      // The client already dropped the body.
    }
  }
}
