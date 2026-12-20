package com.noventa.adapter.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@ControllerAdvice
class ServerErrorAdvice {
  /** Reached on the management port, which ContractFilter does not guard. */
  @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
  void notFound(Exception error, HttpServletResponse response) throws IOException {
    if (!response.isCommitted()) {
      HttpResponses.plain(response, 404, "not found");
    }
  }

  @ExceptionHandler(Exception.class)
  void handle(Exception error, HttpServletResponse response) throws IOException {
    if (!response.isCommitted()) {
      HttpResponses.plain(response, 500, "server error");
    }
  }
}
