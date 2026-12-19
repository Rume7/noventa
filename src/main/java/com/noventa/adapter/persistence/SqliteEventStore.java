package com.noventa.adapter.persistence;

import com.noventa.application.StoreException;
import com.noventa.application.port.outbound.EventStore;
import com.noventa.domain.event.Event;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** SQLite event log. One table, append only. */
public final class SqliteEventStore implements EventStore, AutoCloseable {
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

  private final JdbcTemplate jdbc;
  private final DataSource dataSource;
  private final Object writeLock = new Object();
  private volatile boolean closed;

  public SqliteEventStore(JdbcTemplate jdbc, DataSource dataSource) {
    this.jdbc = jdbc;
    this.dataSource = dataSource;
  }

  public void init() {
    jdbc.execute(SCHEMA);
  }

  @Override
  public void insert(Event event) {
    if (closed) {
      throw new StoreException("store closed");
    }
    synchronized (writeLock) {
      if (closed) {
        throw new StoreException("store closed");
      }
      try {
        jdbc.update(
            """
            insert into events (
              ts, session_id, click_id, party, energy, trigger, place_id, alternative_id, action
            ) values (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            TS.format(Instant.now()),
            event.sessionId(),
            event.clickId(),
            event.party(),
            event.energy(),
            event.trigger(),
            event.placeId(),
            event.alternativeId(),
            event.action());
      } catch (DataAccessException error) {
        throw new StoreException("could not record", error);
      }
    }
  }

  @Override
  public void close() {
    closed = true;
    if (dataSource instanceof AutoCloseable closeable) {
      try {
        closeable.close();
      } catch (Exception ignored) {
        // Tests close the store to force a later insert to fail.
      }
    }
  }
}
