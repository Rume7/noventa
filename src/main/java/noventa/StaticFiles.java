package noventa;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Resolve a request path inside dist/, rejecting traversal. */
final class StaticFiles {
  private StaticFiles() {}

  static Path resolveInside(Path root, String urlPath) {
    String decoded;
    try {
      decoded = decodeUriComponent(urlPath);
    } catch (IllegalArgumentException | CharacterCodingException error) {
      return null;
    }
    if (decoded.indexOf('\0') >= 0) {
      return null;
    }
    String relative = decoded;
    while (relative.startsWith("/")) {
      relative = relative.substring(1);
    }
    Path base;
    try {
      base = root.toRealPath();
    } catch (IOException error) {
      base = root.toAbsolutePath().normalize();
    }
    Path candidate = relative.isEmpty() ? base : base.resolve(relative).normalize();
    if (Files.exists(candidate)) {
      try {
        Path real = candidate.toRealPath();
        if (!real.startsWith(base)) {
          return null;
        }
        return real;
      } catch (IOException error) {
        return null;
      }
    }
    if (!candidate.startsWith(base)) {
      return null;
    }
    return candidate;
  }

  static String decodeUriComponent(String value) throws CharacterCodingException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    int index = 0;
    while (index < value.length()) {
      char current = value.charAt(index);
      if (current == '%') {
        if (index + 2 >= value.length()) {
          throw new IllegalArgumentException("bad escape");
        }
        String hex = value.substring(index + 1, index + 3);
        if (!isHex(hex.charAt(0)) || !isHex(hex.charAt(1))) {
          throw new IllegalArgumentException("bad escape");
        }
        out.write(Integer.parseInt(hex, 16));
        index += 3;
        continue;
      }
      byte[] encoded = String.valueOf(current).getBytes(StandardCharsets.UTF_8);
      out.write(encoded, 0, encoded.length);
      index++;
    }
    return StandardCharsets.UTF_8
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(java.nio.ByteBuffer.wrap(out.toByteArray()))
        .toString();
  }

  private static boolean isHex(char current) {
    return (current >= '0' && current <= '9')
        || (current >= 'a' && current <= 'f')
        || (current >= 'A' && current <= 'F');
  }
}
