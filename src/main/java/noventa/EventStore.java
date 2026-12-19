package noventa;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** SQLite event log. One table, append only. */
public final class EventStore implements AutoCloseable {
  private static final String SCHEMA =
      """
      create table if not exists events (
        id integer primary key,
        ts text not null,
        session_id text not null,
        click_id text,
        party text,
        energy text,
        trigger text,
        place_id text,
        alternative_id text,
        action text not null
      )
      """;
  private static final DateTimeFormatter TS =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

  private final Connection connection;
  private final Object writeLock = new Object();

  private EventStore(Connection connection) {
    this.connection = connection;
  }

  public static EventStore open(Path path) throws IOException, SQLException {
    Path parent = path.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try {
      Class.forName("org.sqlite.JDBC");
    } catch (ClassNotFoundException error) {
      throw new SQLException("sqlite driver missing", error);
    }
    Connection connection = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
    try (Statement statement = connection.createStatement()) {
      statement.execute(SCHEMA);
    }
    return new EventStore(connection);
  }

  public void insert(EventValidator.EventRow row) throws SQLException {
    synchronized (writeLock) {
      try (PreparedStatement statement =
          connection.prepareStatement(
              """
              insert into events (
                ts, session_id, click_id, party, energy, trigger, place_id, alternative_id, action
              ) values (?, ?, ?, ?, ?, ?, ?, ?, ?)
              """)) {
        statement.setString(1, TS.format(Instant.now()));
        statement.setString(2, row.sessionId());
        statement.setString(3, row.clickId());
        statement.setString(4, row.party());
        statement.setString(5, row.energy());
        statement.setString(6, row.trigger());
        statement.setString(7, row.placeId());
        statement.setString(8, row.alternativeId());
        statement.setString(9, row.action());
        statement.executeUpdate();
      }
    }
  }

  @Override
  public void close() throws SQLException {
    connection.close();
  }
}
