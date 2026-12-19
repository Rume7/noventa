package com.noventa.adapter.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Parse one JSON value. Rejects trailing data and invalid syntax. */
final class Json {
  private final String text;
  private int index;

  private Json(String text) {
    this.text = text;
  }

  static Object parse(String text) {
    Json parser = new Json(text);
    parser.skipWhitespace();
    Object value = parser.readValue();
    parser.skipWhitespace();
    if (parser.index != parser.text.length()) {
      throw new JsonException("trailing data");
    }
    return value;
  }

  private Object readValue() {
    if (index >= text.length()) {
      throw new JsonException("unexpected end");
    }
    char current = text.charAt(index);
    return switch (current) {
      case '{' -> readObject();
      case '[' -> readArray();
      case '"' -> readString();
      case 't' -> readLiteral("true", Boolean.TRUE);
      case 'f' -> readLiteral("false", Boolean.FALSE);
      case 'n' -> readLiteral("null", null);
      default -> {
        if (current == '-' || (current >= '0' && current <= '9')) {
          yield readNumber();
        }
        throw new JsonException("unexpected character");
      }
    };
  }

  private Map<String, Object> readObject() {
    expect('{');
    Map<String, Object> object = new LinkedHashMap<>();
    skipWhitespace();
    if (peek('}')) {
      index++;
      return object;
    }
    while (true) {
      skipWhitespace();
      if (index >= text.length() || text.charAt(index) != '"') {
        throw new JsonException("expected object key");
      }
      String key = readString();
      skipWhitespace();
      expect(':');
      skipWhitespace();
      object.put(key, readValue());
      skipWhitespace();
      if (peek('}')) {
        index++;
        return object;
      }
      expect(',');
    }
  }

  private List<Object> readArray() {
    expect('[');
    List<Object> array = new ArrayList<>();
    skipWhitespace();
    if (peek(']')) {
      index++;
      return array;
    }
    while (true) {
      skipWhitespace();
      array.add(readValue());
      skipWhitespace();
      if (peek(']')) {
        index++;
        return array;
      }
      expect(',');
    }
  }

  private String readString() {
    expect('"');
    StringBuilder out = new StringBuilder();
    while (index < text.length()) {
      char current = text.charAt(index++);
      if (current == '"') {
        return out.toString();
      }
      if (current == '\\') {
        if (index >= text.length()) {
          throw new JsonException("unterminated escape");
        }
        char escaped = text.charAt(index++);
        switch (escaped) {
          case '"', '\\', '/' -> out.append(escaped);
          case 'b' -> out.append('\b');
          case 'f' -> out.append('\f');
          case 'n' -> out.append('\n');
          case 'r' -> out.append('\r');
          case 't' -> out.append('\t');
          case 'u' -> out.append(readHexChar());
          default -> throw new JsonException("bad escape");
        }
        continue;
      }
      if (current < 0x20) {
        throw new JsonException("unescaped control");
      }
      out.append(current);
    }
    throw new JsonException("unterminated string");
  }

  private char readHexChar() {
    if (index + 4 > text.length()) {
      throw new JsonException("bad unicode escape");
    }
    int value = 0;
    for (int i = 0; i < 4; i++) {
      char digit = text.charAt(index++);
      int nibble = Character.digit(digit, 16);
      if (nibble < 0) {
        throw new JsonException("bad unicode escape");
      }
      value = (value << 4) + nibble;
    }
    return (char) value;
  }

  private Number readNumber() {
    int start = index;
    if (peek('-')) {
      index++;
    }
    if (index >= text.length()) {
      throw new JsonException("bad number");
    }
    if (peek('0')) {
      index++;
    } else if (text.charAt(index) >= '1' && text.charAt(index) <= '9') {
      index++;
      while (index < text.length() && isDigit(text.charAt(index))) {
        index++;
      }
    } else {
      throw new JsonException("bad number");
    }
    boolean fractional = false;
    if (peek('.')) {
      fractional = true;
      index++;
      if (index >= text.length() || !isDigit(text.charAt(index))) {
        throw new JsonException("bad number");
      }
      while (index < text.length() && isDigit(text.charAt(index))) {
        index++;
      }
    }
    if (peek('e') || peek('E')) {
      fractional = true;
      index++;
      if (peek('+') || peek('-')) {
        index++;
      }
      if (index >= text.length() || !isDigit(text.charAt(index))) {
        throw new JsonException("bad number");
      }
      while (index < text.length() && isDigit(text.charAt(index))) {
        index++;
      }
    }
    String raw = text.substring(start, index);
    try {
      if (!fractional) {
        return Long.parseLong(raw);
      }
      return Double.parseDouble(raw);
    } catch (NumberFormatException error) {
      throw new JsonException("bad number");
    }
  }

  private Object readLiteral(String literal, Object value) {
    if (!text.startsWith(literal, index)) {
      throw new JsonException("bad literal");
    }
    index += literal.length();
    return value;
  }

  private void skipWhitespace() {
    while (index < text.length()) {
      char current = text.charAt(index);
      if (current == ' ' || current == '\n' || current == '\r' || current == '\t') {
        index++;
        continue;
      }
      return;
    }
  }

  private void expect(char expected) {
    if (index >= text.length() || text.charAt(index) != expected) {
      throw new JsonException("expected " + expected);
    }
    index++;
  }

  private boolean peek(char expected) {
    return index < text.length() && text.charAt(index) == expected;
  }

  private static boolean isDigit(char current) {
    return current >= '0' && current <= '9';
  }

  static final class JsonException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    JsonException(String message) {
      super(message);
    }
  }
}
