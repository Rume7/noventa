package com.noventa.adapter.web;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;

/** Read and drop a body we will not use, so keep-alive connections stay usable. */
final class RequestBodies {
  private RequestBodies() {}

  static void discard(HttpServletRequest request) throws IOException {
    if (request.getHeader("Transfer-Encoding") != null) {
      drainAndClose(request);
      return;
    }
    String rawLength = request.getHeader("Content-Length");
    if (rawLength == null) {
      return;
    }
    int length;
    try {
      length = Integer.parseInt(rawLength);
    } catch (NumberFormatException error) {
      drainAndClose(request);
      return;
    }
    if (length < 0 || length > 65536) {
      drainAndClose(request);
      return;
    }
    if (length > 0) {
      drain(request.getInputStream(), length);
    }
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
