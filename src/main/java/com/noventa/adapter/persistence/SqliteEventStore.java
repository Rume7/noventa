package com.noventa.adapter.persistence;

import com.noventa.application.EventCounts;
import com.noventa.application.StoreException;
import com.noventa.application.port.outbound.EventStore;
import com.noventa.domain.event.Event;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.TreeMap;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** SQLite event log. One table, append only, with aggregate counts. */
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
  private final Timer writes;
  private final Counter writeFailures;
  private final Counter readFailures;
  private volatile boolean closed;

  public SqliteEventStore(JdbcTemplate jdbc, DataSource dataSource, MeterRegistry registry) {
    this.jdbc = jdbc;
    this.dataSource = dataSource;
    this.writes =
        Timer.builder("noventa.store.writes")
            .description("Successful event inserts, including the wait for the write lock")
            .register(registry);
    this.writeFailures = failures(registry, "write");
    this.readFailures = failures(registry, "read");
  }

  private static Counter failures(MeterRegistry registry, String operation) {
    return Counter.builder("noventa.store.failures")
        .description("Store operations that threw StoreException")
        .tag("operation", operation)
        .register(registry);
  }

  public void init() {
    jdbc.execute(SCHEMA);
  }

  @Override
  public void insert(Event event) {
    Timer.Sample sample = Timer.start();
    try {
      append(event);
    } catch (StoreException error) {
      writeFailures.increment();
      throw error;
    }
    sample.stop(writes);
  }

  private void append(Event event) {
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
  public EventCounts counts() {
    try {
      return read();
    } catch (StoreException error) {
      readFailures.increment();
      throw error;
    }
  }

  private EventCounts read() {
    if (closed) {
      throw new StoreException("store closed");
    }
    synchronized (writeLock) {
      try {
        Long total = jdbc.queryForObject("select count(*) from events", Long.class);
        return new EventCounts(
            total == null ? 0 : total,
            countBy("action"),
            countBy("party"),
            countBy("energy"),
            countBy("trigger"));
      } catch (DataAccessException error) {
        throw new StoreException("could not read", error);
      }
    }
  }

  // column is always one of the fixed names above, never caller input.
  private Map<String, Long> countBy(String column) {
    Map<String, Long> counts = new TreeMap<>();
    jdbc.query(
        "select "
            + column
            + ", count(*) from events where "
            + column
            + " is not null group by "
            + column,
        row -> {
          counts.put(row.getString(1), row.getLong(2));
        });
    return counts;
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
