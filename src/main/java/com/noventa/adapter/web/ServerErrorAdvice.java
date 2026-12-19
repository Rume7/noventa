package com.noventa.adapter.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

@ControllerAdvice
class ServerErrorAdvice {
  @ExceptionHandler(Exception.class)
  void handle(Exception error, HttpServletResponse response) throws IOException {
    if (!response.isCommitted()) {
      HttpResponses.plain(response, 500, "server error");
    }
  }
}
