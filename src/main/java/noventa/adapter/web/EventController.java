package noventa.adapter.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import noventa.application.StoreException;
import noventa.application.port.inbound.RecordEvent;
import noventa.domain.event.EventValidator;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** POST /api/events writes one validated row. */
@RestController
public class EventController {
  static final int MAX_BODY = 2048;

  private final RecordEvent recordEvent;

  public EventController(RecordEvent recordEvent) {
    this.recordEvent = recordEvent;
  }

  @PostMapping("/api/events")
  public void handleEvent(HttpServletRequest request, HttpServletResponse response)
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
      HttpResponses.plain(response, 400, result.error());
      return;
    }
    HttpResponses.empty(response, 204);
  }

  private byte[] readBody(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    if (request.getHeader("Transfer-Encoding") != null) {
      drainAndClose(request);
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
      HttpResponses.plain(response, 400, "invalid json");
      return null;
    }
    if (length < 0) {
      HttpResponses.plain(response, 400, "invalid json");
      return null;
    }
    if (length > MAX_BODY) {
      if (length <= 65536) {
        drain(request.getInputStream(), length);
      } else {
        drainAndClose(request);
      }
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
