package com.noventa.config;

import com.noventa.adapter.persistence.SqliteEventStore;
import com.noventa.application.EventStatsService;
import com.noventa.application.RecordEventService;
import com.noventa.application.port.inbound.ReadEventStats;
import com.noventa.application.port.inbound.RecordEvent;
import com.noventa.application.port.outbound.EventStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

@Configuration
class NoventaConfig {
  @Bean
  DataSource dataSource(@Value("${noventa.events-db}") String eventsDb) throws IOException {
    Path path = Path.of(eventsDb);
    Path parent = path.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    SQLiteDataSource dataSource = new SQLiteDataSource();
    dataSource.setUrl("jdbc:sqlite:" + path.toAbsolutePath());
    return dataSource;
  }

  @Bean
  JdbcTemplate jdbcTemplate(DataSource dataSource) {
    return new JdbcTemplate(dataSource);
  }

  @Bean
  SqliteEventStore eventStore(JdbcTemplate jdbc, DataSource dataSource, MeterRegistry registry) {
    SqliteEventStore store = new SqliteEventStore(jdbc, dataSource, registry);
    store.init();
    return store;
  }

  @Bean
  RecordEvent recordEvent(EventStore store) {
    return new RecordEventService(store);
  }

  @Bean
  ReadEventStats readEventStats(EventStore store) {
    return new EventStatsService(store);
  }
}
